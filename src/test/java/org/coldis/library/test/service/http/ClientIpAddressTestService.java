package org.coldis.library.test.service.http;

import org.coldis.library.service.http.ClientIpAddressResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Client IP address test service: tells the client IP address resolved for the
 * request.
 */
@RestController
@RequestMapping(path = "client-ip-address")
public class ClientIpAddressTestService {

	/**
	 * Client IP address resolver of the context.
	 */
	@Autowired
	private ClientIpAddressResolver clientIpAddressResolver;

	/**
	 * Resolves the client IP address of the request with the resolver bean.
	 *
	 * @param  request Request.
	 * @return         The client IP address of the request.
	 */
	@RequestMapping(
			path = "resolved",
			method = RequestMethod.GET
	)
	public String resolveClientIpAddress(
			final HttpServletRequest request) {
		return this.clientIpAddressResolver.resolveClientIpAddress(request);
	}

	/**
	 * Resolves the client IP address of the request with the configured resolver
	 * ({@link ClientIpAddressResolver#getConfiguredClientIpAddressResolver()}).
	 *
	 * @param  request Request.
	 * @return         The client IP address of the request.
	 */
	@RequestMapping(
			path = "resolved-by-configured",
			method = RequestMethod.GET
	)
	public String resolveClientIpAddressByConfiguredResolver(
			final HttpServletRequest request) {
		return ClientIpAddressResolver.getConfiguredClientIpAddressResolver().resolveClientIpAddress(request);
	}

	/**
	 * Resolves the client IP address of the request with the resolver bean,
	 * refusing an address in the trusted proxy ranges.
	 *
	 * @param  request Request.
	 * @return         The client IP address of the request, or {@code null} (an
	 *                 empty body) if it is in the trusted proxy ranges.
	 */
	@RequestMapping(
			path = "resolved-rejecting-trusted-proxy-addresses",
			method = RequestMethod.GET
	)
	public String resolveClientIpAddressRejectingTrustedProxyAddresses(
			final HttpServletRequest request) {
		return this.clientIpAddressResolver.resolveClientIpAddress(request, true);
	}

}
