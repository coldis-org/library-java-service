package org.coldis.library.service.resources;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.server.PathContainer;
import org.springframework.web.filter.GenericFilterBean;
import org.springframework.web.util.UrlPathHelper;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

/**
 * Keeps cookies off hashed static resources: a response that any cache may
 * keep (public, immutable) must never carry a cookie, or a shared cache could
 * hand one visitor's cookie to another. Requests whose path matches the hashed
 * path patterns get a response that silently drops every cookie, however a
 * later filter or the session repository adds it ({@code addCookie}, or a
 * {@code Set-Cookie} header). Registered before every other filter, Spring
 * Session's included, so they all write through it. Cookies dropped here are
 * lost on purpose (an anonymous id issued on a bundle request is issued again
 * on the next page). Work behind a cookie still happens (a session created on
 * a static request is still stored); only the header is dropped. The path is
 * the one the handler mapping matches (within the dispatcher servlet's
 * mapping), and the filter runs on every dispatch (forward and error included),
 * so cookies set while a forward or error dispatch runs are dropped too;
 * wrapping twice is harmless. A cookie set before a forward into a hashed file
 * (on the forwarding request's own dispatch) cannot be removed: the servlet API
 * has no header removal (Tomcat ignores a null value), so hashed files must be
 * reached directly, never by a forward.
 */
public class HashedStaticResourceCookieFilter extends GenericFilterBean {

	/**
	 * Path helper (the handler mapping's lookup path).
	 */
	private static final UrlPathHelper URL_PATH_HELPER = new UrlPathHelper();

	/**
	 * Response that drops every cookie.
	 */
	private static class CookieDroppingResponse extends HttpServletResponseWrapper {

		/**
		 * Creates the response.
		 *
		 * @param response Response to be wrapped.
		 */
		CookieDroppingResponse(final HttpServletResponse response) {
			super(response);
		}

		/**
		 * Gets if the header is the cookie header.
		 *
		 * @param  name Header name.
		 * @return      If the header is the cookie header.
		 */
		private static boolean isCookieHeader(
				final String name) {
			return HttpHeaders.SET_COOKIE.equalsIgnoreCase(name);
		}

		/** Drops the cookie. */
		@Override
		public void addCookie(
				final Cookie cookie) {
			// Never set on a cacheable response.
		}

		/** Drops a cookie header, sets any other. */
		@Override
		public void setHeader(
				final String name,
				final String value) {
			if (!CookieDroppingResponse.isCookieHeader(name)) {
				super.setHeader(name, value);
			}
		}

		/** Drops a cookie header, adds any other. */
		@Override
		public void addHeader(
				final String name,
				final String value) {
			if (!CookieDroppingResponse.isCookieHeader(name)) {
				super.addHeader(name, value);
			}
		}

	}

	/**
	 * Path patterns of hashed static resources.
	 */
	private final List<PathPattern> hashedPathPatterns;

	/**
	 * Creates the filter.
	 *
	 * @param hashedPathPatterns Path patterns of hashed static resources.
	 */
	public HashedStaticResourceCookieFilter(final String... hashedPathPatterns) {
		super();
		this.hashedPathPatterns = Arrays.stream(hashedPathPatterns).map(PathPatternParser.defaultInstance::parse).toList();
	}

	/**
	 * Gets if the request is for a hashed static resource.
	 *
	 * @param  request Request.
	 * @return         If the request is for a hashed static resource.
	 */
	private boolean isHashedStaticResource(
			final HttpServletRequest request) {
		final PathContainer path = PathContainer.parsePath(HashedStaticResourceCookieFilter.URL_PATH_HELPER.getLookupPathForRequest(request));
		return this.hashedPathPatterns.stream().anyMatch(pattern -> pattern.matches(path));
	}

	/** Wraps the response of hashed static resources so it carries no cookie. */
	@Override
	public void doFilter(
			final ServletRequest request,
			final ServletResponse response,
			final FilterChain filterChain) throws IOException, ServletException {
		filterChain.doFilter(request,
				(request instanceof final HttpServletRequest httpRequest) && (response instanceof final HttpServletResponse httpResponse)
						&& this.isHashedStaticResource(httpRequest) ? new CookieDroppingResponse(httpResponse) : response);
	}

}
