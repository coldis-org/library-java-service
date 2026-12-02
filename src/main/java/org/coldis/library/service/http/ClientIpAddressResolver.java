package org.coldis.library.service.http;

import java.net.InetAddress;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Objects;

import org.apache.commons.lang3.StringUtils;
import org.coldis.library.helper.IpAddressHelper;
import org.coldis.library.helper.IpAddressRange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Resolves the IP address of the client of a request, trusting the client IP
 * address header ({@value #DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME} by default)
 * only when the connection comes from a trusted proxy.
 * <ul>
 * <li>A connection from an address outside the trusted proxy ranges is the
 * client: its address is returned and every header is ignored.</li>
 * <li>A connection from a trusted proxy: the values of the header are joined,
 * split on commas and walked from right to left (nearest hop first). Entries
 * that are trusted proxies themselves are skipped, and the first one that is
 * not is the client. The walk stops at an entry that is not an IP address
 * literal, and the last address accepted (or the connection address, if none)
 * is returned. If every entry is a trusted proxy, the leftmost is returned;
 * without the header, the connection address.</li>
 * </ul>
 * Text from the header is never returned as is: addresses come back normalized
 * ({@link InetAddress#getHostAddress()}), IPv4-mapped IPv6 addresses as IPv4.
 * With no trusted proxy ranges (the default), the header is never read.
 * <p>
 * Every trusted proxy must append the address it received the connection from
 * to the header (as {@code X-Forwarded-For} is meant to be used), or set the
 * header itself, dropping what the client sent; otherwise the rightmost entry
 * is text the client wrote. Behind a proxy that sets a single-value header
 * instead (such as {@code X-Real-IP}), configure that header.
 * <p>
 * The resolver is a bean ({@link ClientIpAddressAutoConfiguration}); the
 * configured instance is also kept statically
 * ({@link #getConfiguredClientIpAddressResolver()}) for code that is not a bean
 * and cannot have it injected, such as aspects and objects built outside the
 * context. Beans should have it injected. It is process-wide: with several
 * application contexts in one process, the last one to start sets it.
 */
public class ClientIpAddressResolver {

	/**
	 * Logger.
	 */
	private static final Logger LOGGER = LoggerFactory.getLogger(ClientIpAddressResolver.class);

	/**
	 * Default client IP address header.
	 */
	public static final String DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME = "X-Forwarded-For";

	/**
	 * Resolver of the last configuration ({@link ClientIpAddressAutoConfiguration});
	 * before any, one that trusts no proxy.
	 */
	private static volatile ClientIpAddressResolver configuredClientIpAddressResolver = new ClientIpAddressResolver(List.of(),
			ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME);

	/**
	 * Address ranges of the trusted proxies.
	 */
	private volatile List<IpAddressRange> trustedProxyAddressRanges;

	/**
	 * Client IP address header.
	 */
	private final String clientIpAddressHeaderName;

	/**
	 * Resolver.
	 *
	 * @param  trustedProxyAddressRanges Address ranges of the trusted proxies
	 *                                       (CIDR ranges or single addresses;
	 *                                       blank entries are left out).
	 * @param  clientIpAddressHeaderName Client IP address header (the default
	 *                                       one if blank).
	 * @throws IllegalArgumentException  If a range is not valid.
	 */
	public ClientIpAddressResolver(final List<String> trustedProxyAddressRanges, final String clientIpAddressHeaderName) {
		this.trustedProxyAddressRanges = ClientIpAddressResolver.parseTrustedProxyAddressRanges(trustedProxyAddressRanges);
		this.clientIpAddressHeaderName = (StringUtils.isBlank(clientIpAddressHeaderName) ? ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME
				: clientIpAddressHeaderName.strip());
	}

	/**
	 * Parses the address ranges of the trusted proxies.
	 *
	 * @param  trustedProxyAddressRanges Address ranges of the trusted proxies
	 *                                       (blank entries are left out).
	 * @return                           The parsed ranges.
	 * @throws IllegalArgumentException  If a range is not valid.
	 */
	private static List<IpAddressRange> parseTrustedProxyAddressRanges(
			final List<String> trustedProxyAddressRanges) {
		return (trustedProxyAddressRanges == null ? List.of()
				: trustedProxyAddressRanges.stream().filter(StringUtils::isNotBlank).map(IpAddressRange::parse).toList());
	}

	/**
	 * Gets the resolver of the last configuration; before any, one that trusts no
	 * proxy (so it always returns the connection address).
	 *
	 * @return The configured resolver.
	 */
	public static ClientIpAddressResolver getConfiguredClientIpAddressResolver() {
		return ClientIpAddressResolver.configuredClientIpAddressResolver;
	}

	/**
	 * Sets the resolver of the configuration (meant for
	 * {@link ClientIpAddressAutoConfiguration}, and for tests that put it back).
	 *
	 * @param configuredClientIpAddressResolver The configured resolver.
	 */
	public static void setConfiguredClientIpAddressResolver(
			final ClientIpAddressResolver configuredClientIpAddressResolver) {
		ClientIpAddressResolver.configuredClientIpAddressResolver = Objects.requireNonNull(configuredClientIpAddressResolver);
	}

	/**
	 * Sets the address ranges of the trusted proxies at runtime (meant for tests;
	 * a refused list leaves the ranges as they were).
	 *
	 * @param  trustedProxyAddressRanges Address ranges of the trusted proxies
	 *                                       (CIDR ranges or single addresses;
	 *                                       blank entries are left out).
	 * @throws IllegalArgumentException  If a range is not valid.
	 */
	public void setTrustedProxyAddressRanges(
			final List<String> trustedProxyAddressRanges) {
		this.trustedProxyAddressRanges = ClientIpAddressResolver.parseTrustedProxyAddressRanges(trustedProxyAddressRanges);
	}

	/**
	 * Gets the client IP address header.
	 *
	 * @return The client IP address header.
	 */
	public String getClientIpAddressHeaderName() {
		return this.clientIpAddressHeaderName;
	}

	/**
	 * If an address is in a trusted proxy range.
	 *
	 * @param  address Address.
	 * @return         If the address is in a trusted proxy range.
	 */
	private boolean isTrustedProxyAddress(
			final InetAddress address) {
		final List<IpAddressRange> currentTrustedProxyAddressRanges = this.trustedProxyAddressRanges;
		return (address != null) && currentTrustedProxyAddressRanges.stream().anyMatch(trustedProxyAddressRange -> trustedProxyAddressRange.contains(address));
	}

	/**
	 * If a connection comes from a trusted proxy.
	 *
	 * @param  connectionRemoteAddress Remote address of the connection.
	 * @return                         If the connection comes from a trusted proxy
	 *                                 (false if the address is not an IP address
	 *                                 literal).
	 */
	public boolean isConnectionFromTrustedProxy(
			final String connectionRemoteAddress) {
		return this.isTrustedProxyAddress(IpAddressHelper.parseIpAddressLiteral(connectionRemoteAddress));
	}

	/**
	 * Walks the client IP address header from right to left (see the class
	 * description).
	 *
	 * @param  connectionClientIpAddress  Normalized connection address (returned
	 *                                        if no entry is accepted).
	 * @param  clientIpAddressHeaderValue Client IP address header (all its values
	 *                                        joined by commas).
	 * @return                            The client IP address.
	 */
	private String resolveClientIpAddressFromHeader(
			final String connectionClientIpAddress,
			final String clientIpAddressHeaderValue) {
		String resolvedClientIpAddress = connectionClientIpAddress;
		final String[] headerEntries = clientIpAddressHeaderValue.split(",", -1);
		boolean isWalkingHeaderEntries = true;
		for (Integer headerEntryIndex = headerEntries.length - 1; isWalkingHeaderEntries && (headerEntryIndex >= 0); headerEntryIndex--) {
			final InetAddress headerEntryAddress = IpAddressHelper.parseIpAddressLiteral(headerEntries[headerEntryIndex]);
			if (headerEntryAddress == null) {
				ClientIpAddressResolver.LOGGER.debug("Client IP address header entry {} from a trusted proxy is not an IP address literal; the walk stops at {}.",
						headerEntryIndex, resolvedClientIpAddress);
				isWalkingHeaderEntries = false;
			}
			else {
				resolvedClientIpAddress = headerEntryAddress.getHostAddress();
				isWalkingHeaderEntries = this.isTrustedProxyAddress(headerEntryAddress);
			}
		}
		return resolvedClientIpAddress;
	}

	/**
	 * Resolves the IP address of the client (see the class description).
	 *
	 * @param  connectionRemoteAddress    Remote address of the connection.
	 * @param  clientIpAddressHeaderValue Client IP address header (all its values
	 *                                        joined by commas; may be
	 *                                        {@code null}).
	 * @return                            The client IP address (normalized), or
	 *                                    {@code null} if the connection address
	 *                                    is blank. A connection address that is
	 *                                    not an IP address literal (which comes
	 *                                    from the server, not the client) is
	 *                                    returned as it is, and the header is
	 *                                    ignored.
	 */
	public String resolveClientIpAddress(
			final String connectionRemoteAddress,
			final String clientIpAddressHeaderValue) {
		String resolvedClientIpAddress = null;
		if (StringUtils.isNotBlank(connectionRemoteAddress)) {
			final InetAddress connectionAddress = IpAddressHelper.parseIpAddressLiteral(connectionRemoteAddress);
			if (connectionAddress == null) {
				resolvedClientIpAddress = connectionRemoteAddress.strip();
			}
			else {
				resolvedClientIpAddress = connectionAddress.getHostAddress();
				if (this.isTrustedProxyAddress(connectionAddress) && StringUtils.isNotBlank(clientIpAddressHeaderValue)) {
					resolvedClientIpAddress = this.resolveClientIpAddressFromHeader(resolvedClientIpAddress, clientIpAddressHeaderValue);
				}
			}
		}
		return resolvedClientIpAddress;
	}

	/**
	 * Resolves the IP address of the client of a request (see the class
	 * description). The header is read only when the connection comes from a
	 * trusted proxy.
	 *
	 * @param  request Request.
	 * @return         The client IP address (normalized), or {@code null} if the
	 *                 request has no remote address.
	 */
	public String resolveClientIpAddress(
			final HttpServletRequest request) {
		final String connectionRemoteAddress = request.getRemoteAddr();
		String clientIpAddressHeaderValue = null;
		// Only saves reading the header of an untrusted connection: the resolution
		// below checks the connection again and decides on its own.
		if (this.isConnectionFromTrustedProxy(connectionRemoteAddress)) {
			final Enumeration<String> clientIpAddressHeaderValues = request.getHeaders(this.clientIpAddressHeaderName);
			clientIpAddressHeaderValue = (clientIpAddressHeaderValues == null ? null : String.join(",", Collections.list(clientIpAddressHeaderValues)));
		}
		return this.resolveClientIpAddress(connectionRemoteAddress, clientIpAddressHeaderValue);
	}

}
