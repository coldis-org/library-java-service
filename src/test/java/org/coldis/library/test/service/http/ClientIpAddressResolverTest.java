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
	 * Trusted proxy ranges as a service behind internal proxies configures them: private, loopback,
	 * link-local and unique local blocks.
	 */
	private static final List<String> NON_PUBLIC_ADDRESS_RANGES = List.of("127.0.0.0/8", "::1/128", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",
			"169.254.0.0/16", "fe80::/10", "fc00::/7");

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
	 * A resolved address in the trusted proxy ranges is a proxy's: refused
	 * ({@code null}) when the resolver refuses them by default or the call asks
	 * for it, returned otherwise. Client addresses, untrusted connections and
	 * connection addresses that are not literals are not affected.
	 */
	@Test
	@DisplayName("a resolved address in the trusted proxy ranges is refused when asked")
	public void testRejectTrustedProxyAddresses() {
		final ClientIpAddressResolver rejectingResolver = new ClientIpAddressResolver(List.of("10.0.0.0/8", "fd00::/8"), "X-Real-IP", true);
		Assertions.assertTrue(rejectingResolver.isRejectingTrustedProxyAddresses());
		// A trusted proxy without the header, with an invalid one, or with a proxy's
		// address in it.
		Assertions.assertNull(rejectingResolver.resolveClientIpAddress("10.0.0.1", null));
		Assertions.assertNull(rejectingResolver.resolveClientIpAddress("10.0.0.1", "garbage"));
		Assertions.assertNull(rejectingResolver.resolveClientIpAddress("10.0.0.1", "10.0.0.2"));
		Assertions.assertNull(rejectingResolver.resolveClientIpAddress("::ffff:10.0.0.1", "::ffff:10.0.0.2"));
		Assertions.assertNull(rejectingResolver.resolveClientIpAddress("fd00::1", "fd00::2"));
		// A client address, an untrusted connection, a connection address that is not
		// a literal.
		Assertions.assertEquals("203.0.113.1", rejectingResolver.resolveClientIpAddress("10.0.0.1", "203.0.113.1"));
		Assertions.assertEquals("198.51.100.1", rejectingResolver.resolveClientIpAddress("198.51.100.1", "10.0.0.2"));
		Assertions.assertEquals("unix-socket", rejectingResolver.resolveClientIpAddress("unix-socket", null));
		Assertions.assertNull(rejectingResolver.resolveClientIpAddress(" ", null));
		// The call decides over the default, both ways.
		Assertions.assertEquals("10.0.0.1", rejectingResolver.resolveClientIpAddress("10.0.0.1", null, false));
		final ClientIpAddressResolver defaultResolver = new ClientIpAddressResolver(List.of("10.0.0.0/8"), "X-Real-IP");
		Assertions.assertFalse(defaultResolver.isRejectingTrustedProxyAddresses());
		Assertions.assertEquals("10.0.0.1", defaultResolver.resolveClientIpAddress("10.0.0.1", null));
		Assertions.assertNull(defaultResolver.resolveClientIpAddress("10.0.0.1", null, true));
		// A null choice in the call is the resolver's default.
		Assertions.assertNull(rejectingResolver.resolveClientIpAddress("10.0.0.1", null, null));
		Assertions.assertEquals("10.0.0.1", defaultResolver.resolveClientIpAddress("10.0.0.1", null, null));
		Assertions.assertEquals("10.0.0.1", new ClientIpAddressResolver(List.of("10.0.0.0/8"), "X-Real-IP", null).resolveClientIpAddress("10.0.0.1", null));
		// On a request.
		final MockHttpServletRequest proxiedRequest = new MockHttpServletRequest("GET", "/any");
		proxiedRequest.setRemoteAddr("10.0.0.1");
		Assertions.assertTrue(rejectingResolver.isRequestFromTrustedProxy(proxiedRequest));
		Assertions.assertNull(rejectingResolver.resolveClientIpAddress(proxiedRequest));
		Assertions.assertEquals("10.0.0.1", rejectingResolver.resolveClientIpAddress(proxiedRequest, false));
		proxiedRequest.addHeader("X-Real-IP", "203.0.113.30");
		Assertions.assertEquals("203.0.113.30", rejectingResolver.resolveClientIpAddress(proxiedRequest));
		final MockHttpServletRequest directRequest = new MockHttpServletRequest("GET", "/any");
		directRequest.setRemoteAddr("198.51.100.30");
		directRequest.addHeader("X-Real-IP", "10.0.0.2");
		Assertions.assertFalse(rejectingResolver.isRequestFromTrustedProxy(directRequest));
		Assertions.assertEquals("198.51.100.30", rejectingResolver.resolveClientIpAddress(directRequest));
	}

	/**
	 * On the running server: a trusted proxy (the loopback test client) without a
	 * client address gets nothing when trusted proxy addresses are refused, and
	 * the client address when it sends one.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("a trusted proxy without a client address gets nothing when trusted proxy addresses are refused")
	public void testRejectTrustedProxyAddressesOnRequest() throws Exception {
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getClientIpAddressResolvedThrough("resolved-rejecting-trusted-proxy-addresses"));
		this.clientIpAddressResolver.setTrustedProxyAddressRanges(ClientIpAddressResolverTest.LOOPBACK_ADDRESS_RANGES);
		Assertions.assertEquals("", this.getClientIpAddressResolvedThrough("resolved-rejecting-trusted-proxy-addresses"));
		Assertions.assertEquals("", this.getClientIpAddressResolvedThrough("resolved-rejecting-trusted-proxy-addresses", "garbage"));
		Assertions.assertEquals("", this.getClientIpAddressResolvedThrough("resolved-rejecting-trusted-proxy-addresses", "127.0.0.2"));
		Assertions.assertEquals("203.0.113.40", this.getClientIpAddressResolvedThrough("resolved-rejecting-trusted-proxy-addresses", "203.0.113.40"));
		// The bean does not refuse them by default.
		Assertions.assertEquals(ClientIpAddressResolverTest.LOOPBACK_ADDRESS, this.getResolvedClientIpAddress());
	}

	/**
	 * The trusted proxy ranges validation: some must be configured, and each
	 * must be inside a private, loopback, link-local or unique local block
	 * (IPv4-mapped ranges as their IPv4 range); the message names the public
	 * ones.
	 */
	@Test
	@DisplayName("trusted proxy ranges validation: configured and non-public")
	public void testValidateTrustedProxyAddressRanges() {
		new ClientIpAddressResolver(ClientIpAddressResolverTest.NON_PUBLIC_ADDRESS_RANGES, "X-Real-IP").validateTrustedProxyAddressRanges();
		new ClientIpAddressResolver(List.of("10.1.2.0/24", "192.168.1.1", "::ffff:172.16.0.0/108", "fd12::/16"), null).validateTrustedProxyAddressRanges();
		final IllegalStateException noRangeException = Assertions.assertThrows(IllegalStateException.class,
				() -> new ClientIpAddressResolver(List.of(" "), null).validateTrustedProxyAddressRanges());
		Assertions.assertTrue(noRangeException.getMessage().contains("No trusted proxy address range"), noRangeException::getMessage);
		Assertions.assertThrows(IllegalStateException.class, () -> new ClientIpAddressResolver(null, null).validateTrustedProxyAddressRanges());
		for (final String publicRange : List.of("0.0.0.0/0", "::/0", "203.0.113.1", "10.0.0.0/7", "172.16.0.0/11", "100.64.0.0/10", "fe80::/9", "fc00::/6",
				"::ffff:0.0.0.0/96", "::ffff:203.0.113.1", "0.0.0.0", "2001:db8::/32")) {
			final IllegalStateException publicRangeException = Assertions.assertThrows(IllegalStateException.class,
					() -> new ClientIpAddressResolver(List.of("10.0.0.0/8", publicRange), null).validateTrustedProxyAddressRanges(), publicRange);
			Assertions.assertTrue(publicRangeException.getMessage().contains(publicRange), publicRangeException::getMessage);
			Assertions.assertFalse(publicRangeException.getMessage().contains("10.0.0.0/8"), publicRangeException::getMessage);
		}
		// Once validated, ranges set later are validated too, and a refused list
		// leaves the ranges as they were; before, they are not.
		final ClientIpAddressResolver validatedResolver = new ClientIpAddressResolver(List.of("10.0.0.0/8"), null);
		validatedResolver.setTrustedProxyAddressRanges(List.of("0.0.0.0/0"));
		Assertions.assertTrue(validatedResolver.isConnectionFromTrustedProxy("203.0.113.1"));
		validatedResolver.setTrustedProxyAddressRanges(List.of("10.0.0.0/8"));
		validatedResolver.validateTrustedProxyAddressRanges();
		Assertions.assertThrows(IllegalStateException.class, () -> validatedResolver.setTrustedProxyAddressRanges(List.of("10.0.0.0/8", "0.0.0.0/0")));
		Assertions.assertThrows(IllegalStateException.class, () -> validatedResolver.setTrustedProxyAddressRanges(List.of()));
		Assertions.assertFalse(validatedResolver.isConnectionFromTrustedProxy("203.0.113.1"));
		Assertions.assertTrue(validatedResolver.isConnectionFromTrustedProxy("10.0.0.1"));
		validatedResolver.setTrustedProxyAddressRanges(List.of("192.168.0.0/16"));
		Assertions.assertTrue(validatedResolver.isConnectionFromTrustedProxy("192.168.1.1"));
		Assertions.assertFalse(validatedResolver.isConnectionFromTrustedProxy("10.0.0.1"));
	}

	/**
	 * The validation and rejection properties: off by default; with validation
	 * on, the startup fails without ranges or with a public one, and passes with
	 * non-public ranges; rejection on makes the resolver refuse trusted proxy
	 * addresses by default.
	 */
	@Test
	@DisplayName("the validation and rejection properties")
	public void testValidationAndRejectionProperties() {
		final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner().withUserConfiguration(ClientIpAddressAutoConfiguration.class);
		try {
			contextRunner.run(context -> Assertions.assertFalse(context.getBean(ClientIpAddressResolver.class).isRejectingTrustedProxyAddresses()));
			// A failed validation leaves the configured resolver as it was.
			ClientIpAddressResolver.setConfiguredClientIpAddressResolver(this.clientIpAddressResolver);
			contextRunner.withPropertyValues(ClientIpAddressAutoConfiguration.VALIDATE_TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + "=true").run(context -> {
				final Throwable startupFailureCause = ExceptionUtils.getRootCause(context.getStartupFailure());
				Assertions.assertInstanceOf(IllegalStateException.class, startupFailureCause);
				Assertions.assertTrue(startupFailureCause.getMessage().contains("No trusted proxy address range"), startupFailureCause::getMessage);
				Assertions.assertSame(this.clientIpAddressResolver, ClientIpAddressResolver.getConfiguredClientIpAddressResolver());
			});
			contextRunner.withPropertyValues(ClientIpAddressAutoConfiguration.VALIDATE_TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + "=true",
					ClientIpAddressAutoConfiguration.TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + "=10.0.0.0/8,0.0.0.0/0").run(context -> {
						final Throwable startupFailureCause = ExceptionUtils.getRootCause(context.getStartupFailure());
						Assertions.assertInstanceOf(IllegalStateException.class, startupFailureCause);
						Assertions.assertTrue(startupFailureCause.getMessage().contains("0.0.0.0/0"), startupFailureCause::getMessage);
						Assertions.assertSame(this.clientIpAddressResolver, ClientIpAddressResolver.getConfiguredClientIpAddressResolver());
					});
			// A public range without validation still starts, as before.
			contextRunner.withPropertyValues(ClientIpAddressAutoConfiguration.TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + "=0.0.0.0/0")
					.run(context -> Assertions.assertNull(context.getStartupFailure()));
			contextRunner.withPropertyValues(ClientIpAddressAutoConfiguration.VALIDATE_TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + "=true",
					ClientIpAddressAutoConfiguration.REJECT_TRUSTED_PROXY_ADDRESSES_PROPERTY + "=true",
					ClientIpAddressAutoConfiguration.TRUSTED_PROXY_ADDRESS_RANGES_PROPERTY + "="
							+ String.join(",", ClientIpAddressResolverTest.NON_PUBLIC_ADDRESS_RANGES),
					ClientIpAddressAutoConfiguration.HEADER_NAME_PROPERTY + "=X-Real-IP").run(context -> {
						final ClientIpAddressResolver configuredResolver = context.getBean(ClientIpAddressResolver.class);
						Assertions.assertTrue(configuredResolver.isRejectingTrustedProxyAddresses());
						Assertions.assertNull(configuredResolver.resolveClientIpAddress("10.0.0.1", null));
						Assertions.assertEquals("203.0.113.50", configuredResolver.resolveClientIpAddress("10.0.0.1", "203.0.113.50"));
					});
		}
		finally {
			ClientIpAddressResolver.setConfiguredClientIpAddressResolver(this.clientIpAddressResolver);
		}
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
