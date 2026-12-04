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
 * Optionally ({@link ClientIpAddressAutoConfiguration}), the resolver refuses
 * an address that is itself in the trusted proxy ranges (a proxy's, never a
 * client's: a trusted proxy that sent no header, or a header that is not an
 * IP address), returning {@code null} instead, and checks at startup
 * ({@link #validateTrustedProxyAddressRanges()}) that trusted proxy ranges are
 * configured and are all non-public, so no connection from the internet is
 * trusted.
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
	 * If the trusted proxy ranges were validated
	 * ({@link #validateTrustedProxyAddressRanges()}): ranges set later are
	 * validated too.
	 */
	private volatile Boolean areTrustedProxyAddressRangesValidated = false;

	/**
	 * Client IP address header.
	 */
	private final String clientIpAddressHeaderName;

	/**
	 * If a resolved address that is in the trusted proxy ranges is refused
	 * ({@code null} instead) by default.
	 */
	private final Boolean shouldRejectTrustedProxyAddresses;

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
	 * Checks that there are trusted proxy ranges and that every one is
	 * non-public ({@link IpAddressRange#isNonPublic()}).
	 *
	 * @param  trustedProxyAddressRanges Parsed trusted proxy ranges.
	 * @throws IllegalStateException     If there is no range, or a range is not
	 *                                       non-public (the message names it).
	 */
	private static void checkTrustedProxyAddressRanges(
			final List<IpAddressRange> trustedProxyAddressRanges) {
		if (trustedProxyAddressRanges.isEmpty()) {
			throw new IllegalStateException("No trusted proxy address range is configured.");
		}
		final List<String> publicTrustedProxyAddressRanges = trustedProxyAddressRanges.stream()
				.filter(trustedProxyAddressRange -> !trustedProxyAddressRange.isNonPublic()).map(IpAddressRange::toString).toList();
		if (!publicTrustedProxyAddressRanges.isEmpty()) {
			throw new IllegalStateException(
					"Trusted proxy address ranges must be inside a private, loopback, link-local or unique local block: " + publicTrustedProxyAddressRanges);
		}
	}

	/**
	 * Resolver.
	 *
	 * @param  trustedProxyAddressRanges Address ranges of the trusted proxies
	 *                                       (CIDR ranges or single addresses;
	 *                                       blank entries are left out).
	 * @param  clientIpAddressHeaderName   Client IP address header (the default
	 *                                         one if blank).
	 * @param  shouldRejectTrustedProxyAddresses If a resolved address in the trusted
	 *                                         proxy ranges is refused
	 *                                         ({@code null} instead) by default.
	 * @throws IllegalArgumentException    If a range is not valid.
	 */
	public ClientIpAddressResolver(
			final List<String> trustedProxyAddressRanges,
			final String clientIpAddressHeaderName,
			final Boolean shouldRejectTrustedProxyAddresses) {
		this.trustedProxyAddressRanges = ClientIpAddressResolver.parseTrustedProxyAddressRanges(trustedProxyAddressRanges);
		this.clientIpAddressHeaderName = (StringUtils.isBlank(clientIpAddressHeaderName) ? ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME
				: clientIpAddressHeaderName.strip());
		this.shouldRejectTrustedProxyAddresses = Boolean.TRUE.equals(shouldRejectTrustedProxyAddresses);
	}

	/**
	 * Resolver that returns addresses in the trusted proxy ranges.
	 *
	 * @param  trustedProxyAddressRanges Address ranges of the trusted proxies
	 *                                       (CIDR ranges or single addresses;
	 *                                       blank entries are left out).
	 * @param  clientIpAddressHeaderName Client IP address header (the default
	 *                                       one if blank).
	 * @throws IllegalArgumentException  If a range is not valid.
	 */
	public ClientIpAddressResolver(final List<String> trustedProxyAddressRanges, final String clientIpAddressHeaderName) {
		this(trustedProxyAddressRanges, clientIpAddressHeaderName, false);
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
	public synchronized void setTrustedProxyAddressRanges(
			final List<String> trustedProxyAddressRanges) {
		final List<IpAddressRange> parsedTrustedProxyAddressRanges = ClientIpAddressResolver.parseTrustedProxyAddressRanges(trustedProxyAddressRanges);
		if (this.areTrustedProxyAddressRangesValidated) {
			ClientIpAddressResolver.checkTrustedProxyAddressRanges(parsedTrustedProxyAddressRanges);
		}
		this.trustedProxyAddressRanges = parsedTrustedProxyAddressRanges;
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
	 * Gets if a resolved address in the trusted proxy ranges is refused
	 * ({@code null} instead) by default.
	 *
	 * @return If a resolved address in the trusted proxy ranges is refused by
	 *         default.
	 */
	public Boolean isRejectingTrustedProxyAddresses() {
		return this.shouldRejectTrustedProxyAddresses;
	}

	/**
	 * Checks that trusted proxy ranges are configured and that every one is
	 * non-public ({@link IpAddressRange#isNonPublic()}: inside a private,
	 * loopback, link-local or IPv6 unique local block), so no connection from the
	 * internet is trusted. Once it passes, ranges set later
	 * ({@link #setTrustedProxyAddressRanges(List)}) are checked too.
	 *
	 * @throws IllegalStateException If no range is configured, or a range is
	 *                                   not non-public (the message names it).
	 */
	public synchronized void validateTrustedProxyAddressRanges() {
		ClientIpAddressResolver.checkTrustedProxyAddressRanges(this.trustedProxyAddressRanges);
		this.areTrustedProxyAddressRangesValidated = true;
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
	 * If the connection of a request comes from a trusted proxy (its remote
	 * address is in a trusted proxy range).
	 *
	 * @param  request Request.
	 * @return         If the connection of the request comes from a trusted proxy.
	 */
	public boolean isRequestFromTrustedProxy(
			final HttpServletRequest request) {
		return this.isConnectionFromTrustedProxy(request.getRemoteAddr());
	}

	/**
	 * Walks the client IP address header from right to left (see the class
	 * description).
	 *
	 * @param  connectionAddress          Connection address (returned if no
	 *                                        entry is accepted).
	 * @param  clientIpAddressHeaderValue Client IP address header (all its values
	 *                                        joined by commas).
	 * @return                            The client IP address.
	 */
	private InetAddress resolveClientIpAddressFromHeader(
			final InetAddress connectionAddress,
			final String clientIpAddressHeaderValue) {
		InetAddress resolvedClientIpAddress = connectionAddress;
		final String[] headerEntries = clientIpAddressHeaderValue.split(",", -1);
		boolean isWalkingHeaderEntries = true;
		for (Integer headerEntryIndex = headerEntries.length - 1; isWalkingHeaderEntries && (headerEntryIndex >= 0); headerEntryIndex--) {
			final InetAddress headerEntryAddress = IpAddressHelper.parseIpAddressLiteral(headerEntries[headerEntryIndex]);
			if (headerEntryAddress == null) {
				ClientIpAddressResolver.LOGGER.debug("Client IP address header entry {} from a trusted proxy is not an IP address literal; the walk stops at {}.",
						headerEntryIndex, resolvedClientIpAddress.getHostAddress());
				isWalkingHeaderEntries = false;
			}
			else {
				resolvedClientIpAddress = headerEntryAddress;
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
	 * @param  shouldRejectTrustedProxyAddresses If a resolved address in the trusted
	 *                                        proxy ranges is refused
	 *                                        ({@code null} instead); if
	 *                                        {@code null}, as the resolver does
	 *                                        by default.
	 * @return                             The client IP address (normalized), or
	 *                                     {@code null} if the connection address
	 *                                     is blank, or if the resolved address is
	 *                                     in the trusted proxy ranges and
	 *                                     trusted proxy addresses are refused. A
	 *                                     connection address that is not an IP
	 *                                     address literal (which comes from the
	 *                                     server, not the client) is returned as
	 *                                     it is, and the header is ignored.
	 */
	public String resolveClientIpAddress(
			final String connectionRemoteAddress,
			final String clientIpAddressHeaderValue,
			final Boolean shouldRejectTrustedProxyAddresses) {
		String resolvedClientIpAddress = null;
		if (StringUtils.isNotBlank(connectionRemoteAddress)) {
			final InetAddress connectionAddress = IpAddressHelper.parseIpAddressLiteral(connectionRemoteAddress);
			if (connectionAddress == null) {
				resolvedClientIpAddress = connectionRemoteAddress.strip();
			}
			else {
				InetAddress resolvedAddress = connectionAddress;
				if (this.isTrustedProxyAddress(connectionAddress) && StringUtils.isNotBlank(clientIpAddressHeaderValue)) {
					resolvedAddress = this.resolveClientIpAddressFromHeader(connectionAddress, clientIpAddressHeaderValue);
				}
				final Boolean shouldRejectTrustedProxyAddressesInCall = (shouldRejectTrustedProxyAddresses == null ? this.shouldRejectTrustedProxyAddresses
						: shouldRejectTrustedProxyAddresses);
				if (Boolean.TRUE.equals(shouldRejectTrustedProxyAddressesInCall) && this.isTrustedProxyAddress(resolvedAddress)) {
					ClientIpAddressResolver.LOGGER.debug(
							"Resolved client IP address is itself in the trusted proxy ranges (no {}, one that is not an IP address, or only proxy addresses): refused.",
							this.clientIpAddressHeaderName);
				}
				else {
					resolvedClientIpAddress = resolvedAddress.getHostAddress();
				}
			}
		}
		return resolvedClientIpAddress;
	}

	/**
	 * Resolves the IP address of the client (see the class description),
	 * refusing an address in the trusted proxy ranges only if the resolver does
	 * so by default ({@link #isRejectingTrustedProxyAddresses()}).
	 *
	 * @param  connectionRemoteAddress    Remote address of the connection.
	 * @param  clientIpAddressHeaderValue Client IP address header (all its values
	 *                                        joined by commas; may be
	 *                                        {@code null}).
	 * @return                            The client IP address (see
	 *                                    {@link #resolveClientIpAddress(String, String, Boolean)}).
	 */
	public String resolveClientIpAddress(
			final String connectionRemoteAddress,
			final String clientIpAddressHeaderValue) {
		return this.resolveClientIpAddress(connectionRemoteAddress, clientIpAddressHeaderValue, this.shouldRejectTrustedProxyAddresses);
	}

	/**
	 * Resolves the IP address of the client of a request (see the class
	 * description). The header is read only when the connection comes from a
	 * trusted proxy.
	 *
	 * @param  request                     Request.
	 * @param  shouldRejectTrustedProxyAddresses If a resolved address in the trusted
	 *                                         proxy ranges is refused
	 *                                        ({@code null} instead); if
	 *                                        {@code null}, as the resolver does
	 *                                        by default.
	 * @return                             The client IP address (normalized), or
	 *                                     {@code null} if the request has no
	 *                                     remote address, or if the resolved
	 *                                     address is in the trusted proxy ranges
	 *                                     and trusted proxy addresses are
	 *                                     refused.
	 */
	public String resolveClientIpAddress(
			final HttpServletRequest request,
			final Boolean shouldRejectTrustedProxyAddresses) {
		final String connectionRemoteAddress = request.getRemoteAddr();
		String clientIpAddressHeaderValue = null;
		// Only saves reading the header of an untrusted connection: the resolution
		// below checks the connection again and decides on its own.
		if (this.isConnectionFromTrustedProxy(connectionRemoteAddress)) {
			final Enumeration<String> clientIpAddressHeaderValues = request.getHeaders(this.clientIpAddressHeaderName);
			clientIpAddressHeaderValue = (clientIpAddressHeaderValues == null ? null : String.join(",", Collections.list(clientIpAddressHeaderValues)));
		}
		else if (ClientIpAddressResolver.LOGGER.isDebugEnabled() && (request.getHeader(this.clientIpAddressHeaderName) != null)) {
			ClientIpAddressResolver.LOGGER.debug("Client IP address header {} from a connection outside the trusted proxy ranges is ignored.",
					this.clientIpAddressHeaderName);
		}
		return this.resolveClientIpAddress(connectionRemoteAddress, clientIpAddressHeaderValue, shouldRejectTrustedProxyAddresses);
	}

	/**
	 * Resolves the IP address of the client of a request (see the class
	 * description), refusing an address in the trusted proxy ranges only if the
	 * resolver does so by default ({@link #isRejectingTrustedProxyAddresses()}).
	 *
	 * @param  request Request.
	 * @return         The client IP address (see
	 *                 {@link #resolveClientIpAddress(HttpServletRequest, Boolean)}).
	 */
	public String resolveClientIpAddress(
			final HttpServletRequest request) {
		return this.resolveClientIpAddress(request, this.shouldRejectTrustedProxyAddresses);
	}

}
