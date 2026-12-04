package org.coldis.library.test.service.resources;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import org.coldis.library.model.SimpleMessage;
import org.coldis.library.service.serialization.ControllerExceptionHandler;
import org.coldis.library.test.StartTestWithContainerExtension;
import org.coldis.library.test.TestWithContainer;
import org.coldis.library.test.service.ContainerTestHelper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Cache headers of static resources on the running server, with the library
 * defaults: files with a hashed name are public and immutable for a year, every
 * other static file is revalidated on every use, and a missing hashed file is
 * never cacheable.
 */
@TestWithContainer(reuse = true, stopDelay = ContainerTestHelper.CONTAINER_STOP_DELAY_SECONDS)
@ExtendWith(StartTestWithContainerExtension.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@DisplayName("Static resource cache")
public class StaticResourceCacheTest extends ContainerTestHelper {

	/**
	 * Filter that sets cookies on every response, in every way a filter can (as
	 * session, analytics and log filters do), after the library's cookie filter.
	 */
	@TestConfiguration
	public static class CookieSettingFilterConfiguration {

		/**
		 * Registers the cookie setting filter.
		 *
		 * @return The filter registration.
		 */
		@Bean
		public FilterRegistrationBean<OncePerRequestFilter> cookieSettingTestFilter() {
			final FilterRegistrationBean<OncePerRequestFilter> registration = new FilterRegistrationBean<>(new OncePerRequestFilter() {

				@Override
				protected void doFilterInternal(
						final HttpServletRequest request,
						final HttpServletResponse response,
						final FilterChain filterChain) throws ServletException, IOException {
					response.addCookie(new Cookie("added", "value"));
					response.addHeader(HttpHeaders.SET_COOKIE, "header=value");
					response.setHeader("set-cookie", "lowercase=value");
					filterChain.doFilter(request, response);
				}
			});
			registration.setOrder(0);
			return registration;
		}

	}

	/**
	 * HTTP client of the tests.
	 */
	private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5))
			.build();

	/**
	 * Cache control of hashed static resources (library default, a year).
	 */
	private static final String HASHED_CACHE_CONTROL = "max-age=31536000, public, immutable";

	/**
	 * Cache control of the other static resources (library default).
	 */
	private static final String OTHER_CACHE_CONTROL = "no-cache";

	/**
	 * Server port.
	 */
	@LocalServerPort
	private Integer port;

	/**
	 * Object mapper.
	 */
	@Autowired
	private ObjectMapper objectMapper;

	/**
	 * Gets a static resource.
	 *
	 * @param  path      Path of the resource.
	 * @return           The response.
	 * @throws Exception If the request fails.
	 */
	private HttpResponse<String> get(
			final String path) throws Exception {
		final HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path)).timeout(Duration.ofSeconds(10)).GET()
				.build();
		return StaticResourceCacheTest.HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
	}

	/**
	 * Asserts a static resource is served with the given cache control.
	 *
	 * @param  path         Path of the resource.
	 * @param  cacheControl Expected cache control.
	 * @throws Exception    If the request fails.
	 */
	private void assertServedWith(
			final String path,
			final String cacheControl) throws Exception {
		final HttpResponse<String> response = this.get(path);
		Assertions.assertEquals(200, response.statusCode(), path);
		Assertions.assertEquals(List.of(cacheControl), response.headers().allValues(HttpHeaders.CACHE_CONTROL), path);
	}

	/**
	 * Hashed files never carry a cookie, however a filter sets it; other files
	 * keep theirs.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Hashed files never carry a cookie")
	public void testHashedFilesCarryNoCookie() throws Exception {
		final HttpResponse<String> hashed = this.get("/js/application.0123456789abcdef0123.js");
		Assertions.assertEquals(200, hashed.statusCode());
		Assertions.assertEquals(List.of(), hashed.headers().allValues(HttpHeaders.SET_COOKIE));
		final HttpResponse<String> missingHashed = this.get("/js/application.ffffffffffffffffffff.js");
		Assertions.assertEquals(List.of(), missingHashed.headers().allValues(HttpHeaders.SET_COOKIE));
		final HttpResponse<String> other = this.get("/js/plain.js");
		Assertions.assertFalse(other.headers().allValues(HttpHeaders.SET_COOKIE).isEmpty());
	}

	/**
	 * Files with a hashed name, at the root and under folders up to the maximum
	 * depth, are public and immutable.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Hashed files are public and immutable")
	public void testHashedFilesArePublicAndImmutable() throws Exception {
		this.assertServedWith("/js/application.0123456789abcdef0123.js", StaticResourceCacheTest.HASHED_CACHE_CONTROL);
		this.assertServedWith("/0123456789abcdef0123.woff2", StaticResourceCacheTest.HASHED_CACHE_CONTROL);
		this.assertServedWith("/js/chunks/deep/12.abcdef0123456789abcd.chunk.js", StaticResourceCacheTest.HASHED_CACHE_CONTROL);
		// Exactly at the maximum depth (4 folders).
		this.assertServedWith("/js/chunks/deep/deeper/56.abcdef0123456789abcd.chunk.js", StaticResourceCacheTest.HASHED_CACHE_CONTROL);
	}

	/**
	 * Files without a hashed name, and hashed files deeper than the maximum depth,
	 * are revalidated on every use.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Other files are revalidated on every use")
	public void testOtherFilesAreRevalidated() throws Exception {
		this.assertServedWith("/page.html", StaticResourceCacheTest.OTHER_CACHE_CONTROL);
		this.assertServedWith("/js/plain.js", StaticResourceCacheTest.OTHER_CACHE_CONTROL);
		this.assertServedWith("/js/chunks/deep/deeper/deepest/34.abcdef0123456789abcd.chunk.js", StaticResourceCacheTest.OTHER_CACHE_CONTROL);
	}

	/**
	 * A missing hashed file (another version's bundle, during a deploy) is a 404
	 * with the not found code, that no cache may keep.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("A missing hashed file is a 404 without a cache header")
	public void testMissingHashedFileIsNotCacheable() throws Exception {
		final HttpResponse<String> response = this.get("/js/application.ffffffffffffffffffff.js");
		Assertions.assertEquals(404, response.statusCode());
		final SimpleMessage[] messages = this.objectMapper.readValue(response.body(), SimpleMessage[].class);
		Assertions.assertEquals(1, messages.length);
		Assertions.assertEquals(ControllerExceptionHandler.NOT_FOUND_ERROR_CODE, messages[0].getCode());
		Assertions.assertTrue(response.headers().allValues(HttpHeaders.CACHE_CONTROL).stream().noneMatch(value -> value.contains("public")),
				response.headers().allValues(HttpHeaders.CACHE_CONTROL).toString());
	}

}
