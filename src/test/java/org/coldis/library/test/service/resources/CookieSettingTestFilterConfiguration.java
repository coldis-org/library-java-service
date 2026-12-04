package org.coldis.library.test.service.resources;

import java.io.IOException;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Test filter that sets cookies in every way a filter can (as session,
 * analytics and log filters do), and asks for a new container session (whose
 * cookie the container writes itself), at Spring Session's repository filter
 * order, after the library's cookie filter. Part of the
 * shared test context, so no test class splits it; it only acts on requests
 * carrying {@value #HEADER}, so other tests never see its cookies.
 */
@Configuration
public class CookieSettingTestFilterConfiguration {

	/**
	 * Header that turns the filter on for a request.
	 */
	public static final String HEADER = "X-Test-Set-Cookies";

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
				if (request.getHeader(CookieSettingTestFilterConfiguration.HEADER) != null) {
					response.addCookie(new Cookie("added", "value"));
					response.addHeader(HttpHeaders.SET_COOKIE, "header=value");
					response.setHeader("set-cookie", "lowercase=value");
					request.getSession(true);
				}
				filterChain.doFilter(request, response);
			}
		});
		// Spring Session's repository filter order: the library's cookie filter must
		// run before it.
		registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 50);
		return registration;
	}

}
