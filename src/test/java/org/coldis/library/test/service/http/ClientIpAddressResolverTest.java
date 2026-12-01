package org.coldis.library.test.service.http;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.coldis.library.service.http.ClientIpAddressAutoConfiguration;
import org.coldis.library.service.http.ClientIpAddressResolver;
import org.coldis.library.test.StartTestWithContainerExtension;
import org.coldis.library.test.TestWithContainer;
import org.coldis.library.test.service.ContainerTestHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Client IP address resolution on the running server: the test client connects
 * from loopback, so each test sets the trusted proxy ranges that make loopback
 * a trusted proxy or not.
 */
@TestWithContainer(reuse = true, stopDelay = ContainerTestHelper.CONTAINER_STOP_DELAY_SECONDS)
@ExtendWith(StartTestWithContainerExtension.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@DisplayName("Client IP address resolver")
public class ClientIpAddressResolverTest extends ContainerTestHelper {

	/**
	 * HTTP client of the tests.
	 */
	private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5))
			.build();

	/**
	 * Address the test client connects from.
	 */
	private static final String LOOPBACK_ADDRESS = "127.0.0.1";

	/**
	 * Trusted proxy ranges that make the test client a trusted proxy.
	 */
	private static final List<String> LOOPBACK_ADDRESS_RANGES = List.of("127.0.0.0/8", "::1");

	/**
	 * Server port.
	 */
	@LocalServerPort
	private Integer port;

	/**
	 * Client IP address resolver of the context.
	 */
	@Autowired
	private ClientIpAddressResolver clientIpAddressResolver;

	/**
	 * Puts the trusted proxy ranges back to their default (none), so the shared
	 * context is left as configured.
	 */
	@AfterEach
	public void resetTrustedProxyAddressRanges() {
		this.clientIpAddressResolver.setTrustedProxyAddressRanges(List.of());
	}

	/**
	 * Gets the client IP address the server resolves for a request.
	 *
	 * @param  path                        Path of the test service operation.
	 * @param  clientIpAddressHeaderValues Values of the client IP address header,
	 *                                         one header line each.
	 * @return                             The resolved client IP address.
	 * @throws Exception                   If the request fails.
	 */
	private String getClientIpAddressResolvedThrough(
			final String path,
			final String... clientIpAddressHeaderValues) throws Exception {
		final HttpRequest.Builder requestBuilder = HttpRequest
				.newBuilder(URI.create("http://" + ClientIpAddressResolverTest.LOOPBACK_ADDRESS + ":" + this.port + "/client-ip-address/" + path))
				.timeout(Duration.ofSeconds(10)).GET();
		for (final String clientIpAddressHeaderValue : clientIpAddressHeaderValues) {
			requestBuilder.header(ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME, clientIpAddressHeaderValue);
		}
		final HttpResponse<String> response = ClientIpAddressResolverTest.HTTP_CLIENT.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofString());
		Assertions.assertEquals(200, response.statusCode(), response::body);
		return response.body();
	}

	/**
	 * Gets the client IP address the server resolves for a request, with the
	 * resolver bean.
	 *
	 * @param  clientIpAddressHeaderValues Values of the client IP address header,
	 *                                         one header line each.
	 * @return                             The resolved client IP address.
	 * @throws Exception                   If the request fails.
	 */
	private String getResolvedClientIpAddress(
			final String... clientIpAddressHeaderValues) throws Exception {
		return this.getClientIpAddressResolvedThrough("resolved", clientIpAddressHeaderValues);
	}

	/**
	 * By default no proxy is trusted: the header is ignored, and the configured
	 * resolver is the bean.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("by default no proxy is trusted and the configured resolver is the bean")
	public void testDefaultTrustsNoProxy() throws Exception {
		Assertions.assertSame(this.clientIpAddressResolver, ClientIpAddressResolver.getConfiguredClientIpAddressResolver());
		Assertions.assertEquals(ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME, this.clientIpAddressResolver.getClientIpAddressHeaderName());
		Assertions.assertFalse(this.clientIpAddressResolver.isConnectionFromTrustedProxy(ClientIpAddressResolverTest.LOOPBACK_ADDRESS));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("203.0.113.1"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getClientIpAddressResolvedThrough("resolved-by-configured", "203.0.113.1"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress());
	}

	/**
	 * A connection from a trusted proxy with a single address in the header (as
	 * a proxy that sets a single-value header sends it) gets that address.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("a trusted proxy's single-value header is the client address")
	public void testTrustedProxySingleValue() throws Exception {
		this.clientIpAddressResolver.setTrustedProxyAddressRanges(ClientIpAddressResolverTest.LOOPBACK_ADDRESS_RANGES);
		Assertions.assertTrue(this.clientIpAddressResolver.isConnectionFromTrustedProxy(ClientIpAddressResolverTest.LOOPBACK_ADDRESS));
		Assertions.assertEquals("203.0.113.7", this.getResolvedClientIpAddress("203.0.113.7"));
		Assertions.assertEquals("203.0.113.7", this.getResolvedClientIpAddress(" 203.0.113.7 "));
		Assertions.assertEquals("203.0.113.7", this.getClientIpAddressResolvedThrough("resolved-by-configured", "203.0.113.7"));
		// Without the header, the connection address.
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress());
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress(" "));
	}

	/**
	 * A connection from outside the trusted ranges is the client: every header
	 * it sends is ignored.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("a connection from an untrusted address ignores spoofed headers")
	public void testUntrustedConnectionIgnoresHeader() throws Exception {
		this.clientIpAddressResolver.setTrustedProxyAddressRanges(List.of("10.0.0.0/8"));
		Assertions.assertFalse(this.clientIpAddressResolver.isConnectionFromTrustedProxy(ClientIpAddressResolverTest.LOOPBACK_ADDRESS));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("203.0.113.1"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("203.0.113.1, 10.0.0.5"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("10.0.0.5"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("203.0.113.1", "203.0.113.2"));
	}

	/**
	 * The header is walked from right to left: trusted proxies are skipped, the
	 * first address that is not one is the client, and what an untrusted hop
	 * added before it (spoofed entries) is ignored.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("the header is walked from right to left, skipping trusted proxies")
	public void testRightToLeftWalk() throws Exception {
		this.clientIpAddressResolver.setTrustedProxyAddressRanges(List.of("10.0.0.0/8", "127.0.0.0/8"));
		Assertions.assertEquals("203.0.113.9", this.getResolvedClientIpAddress("spoofed, 203.0.113.9, 10.0.0.5"));
		Assertions.assertEquals("203.0.113.9", this.getResolvedClientIpAddress("198.51.100.1, 203.0.113.9, 10.0.0.5, 10.0.0.6"));
		// Every entry a trusted proxy: the leftmost.
		Assertions.assertEquals("10.0.0.1", this.getResolvedClientIpAddress("10.0.0.1, 10.0.0.2, 10.0.0.3"));
	}

	/**
	 * The walk stops at an entry that is not an IP address literal, and returns
	 * the last address accepted, or the connection address if none was: text
	 * from the header is never returned, and names are never looked up.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("an entry that is not an IP address literal stops the walk")
	public void testInvalidEntryStopsWalk() throws Exception {
		this.clientIpAddressResolver.setTrustedProxyAddressRanges(List.of("10.0.0.0/8", "127.0.0.0/8"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("garbage"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("<script>alert(1)</script>"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("203.0.113.1, localhost"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("203.0.113.1, 203.0.113.2:8080"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("203.0.113.1, 127.1"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("203.0.113.1, 010.0.0.1"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("203.0.113.1,"));
		// The last accepted address: the trusted hop that sent the invalid entry.
		Assertions.assertEquals("10.0.0.5", this.getResolvedClientIpAddress("garbage, 10.0.0.5"));
		Assertions.assertEquals("10.0.0.5", this.getResolvedClientIpAddress("203.0.113.1, , 10.0.0.5"));
	}

	/**
	 * IPv6 entries (with brackets or a zone), IPv4-mapped IPv6 entries (as IPv4)
	 * and trusted IPv6 ranges.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("IPv6, IPv4-mapped and zoned entries are normalized")
	public void testIpv6Entries() throws Exception {
		this.clientIpAddressResolver.setTrustedProxyAddressRanges(List.of("127.0.0.0/8", "2001:db8:ffff::/48"));
		Assertions.assertEquals("2001:db8:0:0:0:0:0:1", this.getResolvedClientIpAddress("2001:db8::1"));
		Assertions.assertEquals("2001:db8:0:0:0:0:0:2", this.getResolvedClientIpAddress("[2001:DB8::2]"));
		Assertions.assertEquals("fe80:0:0:0:0:0:0:1", this.getResolvedClientIpAddress("fe80::1%eth0"));
		Assertions.assertEquals("203.0.113.4", this.getResolvedClientIpAddress("::ffff:203.0.113.4"));
		Assertions.assertEquals("2001:db8:0:0:0:0:0:3", this.getResolvedClientIpAddress("2001:db8::3, 2001:db8:ffff::9"));
		// An IPv4-mapped address in a trusted IPv4 range is a trusted proxy.
		Assertions.assertEquals("203.0.113.5", this.getResolvedClientIpAddress("203.0.113.5, ::ffff:127.0.0.2"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("2001:db8::1::2"));
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress("2001:db8:0:0:0:0:0:0:1"));
	}

	/**
	 * The values of a header sent on several lines are joined, in order, before
	 * the walk.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("a header on several lines is joined before the walk")
	public void testMultiValuedHeader() throws Exception {
		this.clientIpAddressResolver.setTrustedProxyAddressRanges(List.of("10.0.0.0/8", "127.0.0.0/8"));
		Assertions.assertEquals("203.0.113.10", this.getResolvedClientIpAddress("198.51.100.1, 203.0.113.10", "10.0.0.6"));
		Assertions.assertEquals("203.0.113.11", this.getResolvedClientIpAddress("203.0.113.10", "203.0.113.11"));
		Assertions.assertEquals("10.0.0.6", this.getResolvedClientIpAddress("garbage", "10.0.0.6"));
	}

	/**
	 * The resolution from a connection address and a header value, without a
	 * request: connection addresses that are IPv6, IPv4-mapped, zoned, blank or
	 * not literals.
	 */
	@Test
	@DisplayName("resolution from a connection address and a header value")
	public void testResolutionFromValues() {
		final ClientIpAddressResolver resolver = new ClientIpAddressResolver(List.of("10.0.0.0/8", "fd00::/8"), null);
		Assertions.assertEquals(ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME, resolver.getClientIpAddressHeaderName());
		Assertions.assertNull(resolver.resolveClientIpAddress(null, "203.0.113.1"));
		Assertions.assertNull(resolver.resolveClientIpAddress(" ", "203.0.113.1"));
		// A connection address that is not a literal comes from the server: as is,
		// and never trusted.
		Assertions.assertEquals("unix-socket", resolver.resolveClientIpAddress("unix-socket", "203.0.113.1"));
		Assertions.assertFalse(resolver.isConnectionFromTrustedProxy("unix-socket"));
		Assertions.assertFalse(resolver.isConnectionFromTrustedProxy(null));
		// IPv4-mapped and IPv6 connection addresses.
		Assertions.assertTrue(resolver.isConnectionFromTrustedProxy("::ffff:10.1.2.3"));
		Assertions.assertEquals("203.0.113.1", resolver.resolveClientIpAddress("::ffff:10.1.2.3", "203.0.113.1"));
		Assertions.assertEquals("198.51.100.2", resolver.resolveClientIpAddress("::ffff:198.51.100.2", "203.0.113.1"));
		Assertions.assertEquals("203.0.113.1", resolver.resolveClientIpAddress("fd00::1%eth0", "203.0.113.1"));
		Assertions.assertEquals("2001:db8:0:0:0:0:0:1", resolver.resolveClientIpAddress("2001:db8::1%2", "203.0.113.1"));
		Assertions.assertEquals("fd00:0:0:0:0:0:0:1", resolver.resolveClientIpAddress("fd00::1", null));
		// The header name is configurable.
		final ClientIpAddressResolver realIpResolver = new ClientIpAddressResolver(List.of(" ", "10.0.0.0/8"), " X-Real-IP ");
		Assertions.assertEquals("X-Real-IP", realIpResolver.getClientIpAddressHeaderName());
		Assertions.assertEquals("203.0.113.1", realIpResolver.resolveClientIpAddress("10.0.0.1", "203.0.113.1"));
		// No ranges trusts nothing.
		Assertions.assertEquals("10.0.0.1", new ClientIpAddressResolver(null, null).resolveClientIpAddress("10.0.0.1", "203.0.113.1"));
		// An invalid range is refused, and the ranges stay as they were.
		Assertions.assertThrows(IllegalArgumentException.class, () -> resolver.setTrustedProxyAddressRanges(List.of("10.0.0.0/8", "10.0.0.0/33")));
		Assertions.assertTrue(resolver.isConnectionFromTrustedProxy("10.0.0.1"));
		Assertions.assertTrue(resolver.isConnectionFromTrustedProxy("fd00::1"));
	}

	/**
	 * A request is read through the configured header name, and only that one.
	 */
	@Test
	@DisplayName("a request is read through the configured header")
	public void testConfiguredHeaderOnRequest() {
		final ClientIpAddressResolver realIpResolver = new ClientIpAddressResolver(List.of("10.0.0.0/8"), "X-Real-IP");
		final MockHttpServletRequest proxiedRequest = new MockHttpServletRequest("GET", "/any");
		proxiedRequest.setRemoteAddr("10.0.0.1");
		proxiedRequest.addHeader("X-Real-IP", "203.0.113.20");
		proxiedRequest.addHeader(ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME, "198.51.100.20");
		Assertions.assertEquals("203.0.113.20", realIpResolver.resolveClientIpAddress(proxiedRequest));
		final MockHttpServletRequest requestWithoutConfiguredHeader = new MockHttpServletRequest("GET", "/any");
		requestWithoutConfiguredHeader.setRemoteAddr("10.0.0.1");
		requestWithoutConfiguredHeader.addHeader(ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME, "198.51.100.20");
		Assertions.assertEquals("10.0.0.1", realIpResolver.resolveClientIpAddress(requestWithoutConfiguredHeader));
		// A connection from outside the trusted ranges ignores the configured header.
		final MockHttpServletRequest directRequest = new MockHttpServletRequest("GET", "/any");
		directRequest.setRemoteAddr("198.51.100.30");
		directRequest.addHeader("X-Real-IP", "203.0.113.20");
		Assertions.assertEquals("198.51.100.30", realIpResolver.resolveClientIpAddress(directRequest));
	}

	/**
	 * The properties: no proxy trusted and {@code X-Forwarded-For} by default, the
	 * configured ranges and header otherwise, and an invalid range fails the
	 * startup.
	 */
	@Test
	@DisplayName("the properties: defaults, configured values and an invalid range")
	public void testPropertiesDefaultsConfiguredValuesAndInvalidRangeFailsStartup() {
		final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner().withUserConfiguration(ClientIpAddressAutoConfiguration.class);
		try {
			contextRunner.run(context -> {
				final ClientIpAddressResolver defaultResolver = context.getBean(ClientIpAddressResolver.class);
				Assertions.assertSame(defaultResolver, ClientIpAddressResolver.getConfiguredClientIpAddressResolver());
				Assertions.assertEquals(ClientIpAddressResolver.DEFAULT_CLIENT_IP_ADDRESS_HEADER_NAME, defaultResolver.getClientIpAddressHeaderName());
				Assertions.assertFalse(defaultResolver.isConnectionFromTrustedProxy(ClientIpAddressResolverTest.LOOPBACK_ADDRESS));
			});
			contextRunner
					.withPropertyValues(ClientIpAddressAutoConfiguration.TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + "=10.0.0.0/8, 192.0.2.1",
							ClientIpAddressAutoConfiguration.HEADER_NAME_PROPERTY + "=X-Real-IP")
					.run(context -> {
						final ClientIpAddressResolver configuredResolver = context.getBean(ClientIpAddressResolver.class);
						Assertions.assertEquals("X-Real-IP", configuredResolver.getClientIpAddressHeaderName());
						Assertions.assertTrue(configuredResolver.isConnectionFromTrustedProxy("10.9.8.7"));
						Assertions.assertTrue(configuredResolver.isConnectionFromTrustedProxy("192.0.2.1"));
						Assertions.assertFalse(configuredResolver.isConnectionFromTrustedProxy("192.0.2.2"));
					});
			contextRunner.withPropertyValues(ClientIpAddressAutoConfiguration.TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + "=10.0.0.0/8,proxy.example")
					.run(context -> {
						final Throwable startupFailureCause = ExceptionUtils.getRootCause(context.getStartupFailure());
						Assertions.assertInstanceOf(IllegalArgumentException.class, startupFailureCause);
						Assertions.assertTrue(startupFailureCause.getMessage().contains("proxy.example"), startupFailureCause::getMessage);
					});
		}
		finally {
			ClientIpAddressResolver.setConfiguredClientIpAddressResolver(this.clientIpAddressResolver);
		}
	}

}
