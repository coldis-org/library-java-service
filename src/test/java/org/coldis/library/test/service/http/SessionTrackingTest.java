package org.coldis.library.test.service.http;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;

import org.coldis.library.test.StartTestWithContainerExtension;
import org.coldis.library.test.TestWithContainer;
import org.coldis.library.test.service.ContainerTestHelper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

import jakarta.servlet.ServletContext;
import jakarta.servlet.SessionTrackingMode;

/**
 * Session tracking on the running server: the session id travels only in a
 * cookie, never in a URL, even for a client that sends no cookie.
 */
@TestWithContainer(reuse = true, stopDelay = ContainerTestHelper.CONTAINER_STOP_DELAY_SECONDS)
@ExtendWith(StartTestWithContainerExtension.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@DisplayName("Session tracking")
public class SessionTrackingTest extends ContainerTestHelper {

	/**
	 * HTTP client of the tests (no cookie handler: it never sends a cookie back,
	 * as a browser with cookies disabled).
	 */
	private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5))
			.build();

	/**
	 * Server port.
	 */
	@LocalServerPort
	private int port;

	/**
	 * Servlet context of the running server.
	 */
	@Autowired
	private ServletContext servletContext;

	/**
	 * Tests that the server tracks sessions by cookie only.
	 */
	@Test
	@DisplayName("Tracks sessions by cookie only")
	public void testTrackingModesAreCookieOnly() {
		Assertions.assertEquals(Set.of(SessionTrackingMode.COOKIE), this.servletContext.getEffectiveSessionTrackingModes());
	}

	/**
	 * Tests that a client without cookies gets URLs without the session id, and
	 * the session cookie still set.
	 *
	 * @throws Exception If the request fails.
	 */
	@Test
	@DisplayName("Never writes the session id into a URL for a client without cookies")
	public void testEncodedUrlHasNoSessionId() throws Exception {
		// Step 1: a client that sends no cookie asks for a URL encoded in a new session.
		final HttpResponse<String> response = SessionTrackingTest.HTTP_CLIENT.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/session-tracking/encoded-url")).GET().build(),
				HttpResponse.BodyHandlers.ofString());

		// Verify: the URL is unchanged (no ;jsessionid) and the session id went to a cookie.
		Assertions.assertEquals(200, response.statusCode());
		Assertions.assertEquals(SessionTrackingTestService.ENCODED_PATH, response.body());
		Assertions.assertTrue(response.headers().allValues("Set-Cookie").stream().anyMatch(setCookie -> setCookie.startsWith("JSESSIONID=")),
				"the session cookie was not set: " + response.headers().allValues("Set-Cookie"));
	}

}
