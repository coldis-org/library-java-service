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
 * startup.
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
	 * Creates the client IP address resolver, and makes it the configured one
	 * ({@link ClientIpAddressResolver#getConfiguredClientIpAddressResolver()}).
	 *
	 * @param  trustedProxyAddressRanges Address ranges of the trusted proxies
	 *                                       (comma-separated, split here so the
	 *                                       split does not depend on the context's
	 *                                       conversion service).
	 * @param  clientIpAddressHeaderName Client IP address header.
	 * @return                           The client IP address resolver.
	 * @throws IllegalArgumentException  If a range is not valid (fails the
	 *                                       startup).
	 */
	@Bean
	public ClientIpAddressResolver clientIpAddressResolver(
			@Value("${" + ClientIpAddressAutoConfiguration.TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + ":}")
			final String trustedProxyAddressRanges,
			@Value("${" + ClientIpAddressAutoConfiguration.HEADER_NAME_PROPERTY + ":" + ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME + "}")
			final String clientIpAddressHeaderName) {
		final List<String> trustedProxyAddressRangeList = (trustedProxyAddressRanges == null ? List.of()
				: Arrays.asList(trustedProxyAddressRanges.split(",", -1)));
		final ClientIpAddressResolver clientIpAddressResolver = new ClientIpAddressResolver(trustedProxyAddressRangeList, clientIpAddressHeaderName);
		ClientIpAddressResolver.setConfiguredClientIpAddressResolver(clientIpAddressResolver);
		return clientIpAddressResolver;
	}

}
