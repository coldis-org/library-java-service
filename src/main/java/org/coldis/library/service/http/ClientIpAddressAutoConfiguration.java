package org.coldis.library.service.http;

import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Client IP address configuration (see {@link ClientIpAddressResolver}), for
 * servlet services. No proxy is trusted by default, so the client IP address is
 * the connection address until {@value #TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY}
 * lists the proxies in front of the service. An invalid range fails the
 * startup. Optionally, the startup also fails unless trusted proxy ranges are
 * configured and all non-public ({@value #VALIDATE_TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY}),
 * and the resolver refuses resolved addresses in the trusted proxy ranges
 * ({@value #REJECT_TRUSTED_PROXY_ADDRESSES_PROPERTY}); both are off by default.
 */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ClientIpAddressAutoConfiguration {

	/**
	 * Address ranges of the trusted proxies (comma-separated CIDR ranges or single
	 * addresses; empty by default: no proxy is trusted).
	 */
	public static final String TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY = "org.coldis.library.service.client-ip-address.trusted-proxy-address-ranges";

	/**
	 * Client IP address header ({@value ClientIpAddressResolver#DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME}
	 * by default).
	 */
	public static final String HEADER_NAME_PROPERTY = "org.coldis.library.service.client-ip-address.header-name";

	/**
	 * If the startup fails unless trusted proxy ranges are configured and every
	 * one is non-public ({@link ClientIpAddressResolver#validateTrustedProxyAddressRanges()};
	 * false by default).
	 */
	public static final String VALIDATE_TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY = "org.coldis.library.service.client-ip-address.validate-trusted-proxy-address-ranges";

	/**
	 * If the resolver refuses ({@code null} instead) a resolved address that is
	 * in the trusted proxy ranges, by default (false by default).
	 */
	public static final String REJECT_TRUSTED_PROXY_ADDRESSES_PROPERTY = "org.coldis.library.service.client-ip-address.reject-trusted-proxy-addresses";

	/**
	 * Creates the client IP address resolver, and makes it the configured one
	 * ({@link ClientIpAddressResolver#getConfiguredClientIpAddressResolver()}).
	 *
	 * @param  trustedProxyAddressRanges Address ranges of the trusted proxies
	 *                                       (comma-separated, split here so the
	 *                                       split does not depend on the context's
	 *                                       conversion service).
	 * @param  clientIpAddressHeaderName          Client IP address header.
	 * @param  shouldValidateTrustedProxyAddressRanges If the trusted proxy ranges
	 *                                                must be configured and
	 *                                                non-public.
	 * @param  shouldRejectTrustedProxyAddresses        If resolved addresses in the
	 *                                                trusted proxy ranges are
	 *                                                refused by default.
	 * @return                                    The client IP address resolver.
	 * @throws IllegalArgumentException           If a range is not valid (fails
	 *                                                the startup).
	 * @throws IllegalStateException              If the ranges are validated and
	 *                                                none is configured or one is
	 *                                                public (fails the startup).
	 */
	@Bean
	public ClientIpAddressResolver clientIpAddressResolver(
			@Value("${" + ClientIpAddressAutoConfiguration.TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + ":}")
			final String trustedProxyAddressRanges,
			@Value("${" + ClientIpAddressAutoConfiguration.HEADER_NAME_PROPERTY + ":" + ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME + "}")
			final String clientIpAddressHeaderName,
			@Value("${" + ClientIpAddressAutoConfiguration.VALIDATE_TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + ":false}")
			final Boolean shouldValidateTrustedProxyAddressRanges,
			@Value("${" + ClientIpAddressAutoConfiguration.REJECT_TRUSTED_PROXY_ADDRESSES_PROPERTY + ":false}")
			final Boolean shouldRejectTrustedProxyAddresses) {
		final List<String> trustedProxyAddressRangeList = (trustedProxyAddressRanges == null ? List.of()
				: Arrays.asList(trustedProxyAddressRanges.split(",", -1)));
		final ClientIpAddressResolver clientIpAddressResolver = new ClientIpAddressResolver(trustedProxyAddressRangeList, clientIpAddressHeaderName,
				shouldRejectTrustedProxyAddresses);
		if (Boolean.TRUE.equals(shouldValidateTrustedProxyAddressRanges)) {
			clientIpAddressResolver.validateTrustedProxyAddressRanges();
		}
		ClientIpAddressResolver.setConfiguredClientIpAddressResolver(clientIpAddressResolver);
		return clientIpAddressResolver;
	}

}
