package org.coldis.library.test.service.http;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Session tracking test service: creates a container session and encodes a URL
 * the way a page or a redirect would.
 */
@RestController
@RequestMapping(path = "session-tracking")
public class SessionTrackingTestService {

	/**
	 * Path the service encodes.
	 */
	public static final String ENCODED_PATH = "/session-tracking/next";

	/**
	 * Creates a session and returns the encoded URL of {@link #ENCODED_PATH}.
	 *
	 * @param  request  Request.
	 * @param  response Response.
	 * @return          The URL as {@code encodeURL} writes it.
	 */
	@RequestMapping(
			path = "encoded-url",
			method = RequestMethod.GET
	)
	public String encodeUrl(
			final HttpServletRequest request,
			final HttpServletResponse response) {
		request.getSession(true);
		return response.encodeURL(SessionTrackingTestService.ENCODED_PATH);
	}

}
