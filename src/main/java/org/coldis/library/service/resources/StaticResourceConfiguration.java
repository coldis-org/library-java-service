package org.coldis.library.service.resources;

import java.time.Duration;
import java.util.EnumSet;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import jakarta.annotation.PostConstruct;
import jakarta.servlet.DispatcherType;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Static resources (classpath {@code static/} and {@code public/}).
 *
 * Only files whose names carry a content hash (the hashed file name pattern) are
 * cached for long, as public and immutable: a new content gets a new name, so a
 * cached copy is never stale. Every other static file (an HTML page, an image
 * without a hash) is revalidated on every use by default. The choice is made by
 * the static resource handler on a file it found, so a missing hashed file is a
 * 404 without a cache header, and nothing served by a controller is affected.
 * A cacheable response never carries a cookie: hashed static resources go
 * through {@link HashedStaticResourceCookieFilter}, which drops every cookie
 * any other filter sets on them.
 */
@Configuration
public class StaticResourceConfiguration implements WebMvcConfigurer {

	/**
	 * Locations of the static resources.
	 */
	private static final String[] RESOURCE_LOCATIONS = { "classpath:/static/", "classpath:/public/" };

	/**
	 * Path pattern of every static resource.
	 */
	private static final String ALL_RESOURCES_PATH_PATTERN = "/**";

	/**
	 * Order of the cookie filter of hashed static resources: before every other
	 * filter that may set a cookie (Spring Session's repository filter is at
	 * {@code HIGHEST_PRECEDENCE + 50}), right after the request observation and
	 * the request deadline.
	 */
	public static final int COOKIE_FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 3;

	/**
	 * Environment variable to be used in the static resources.
	 */
	@Value("${environment}")
	private String environment;

	/**
	 * How long static resources without a hashed name are cached. Zero (the
	 * default) revalidates them on every use ({@code no-cache}).
	 */
	@Value("${org.coldis.configuration.resources.static.cache:0}")
	private Duration cacheDuration;

	/**
	 * How long static resources with a hashed name are cached (public and
	 * immutable). Zero caches them as the other static resources.
	 */
	@Value("${org.coldis.configuration.resources.static.hashed.cache:365d}")
	private Duration hashedCacheDuration;

	/**
	 * Regular expression the whole file name (last path segment) of a hashed
	 * static resource matches. Only non-capturing groups ({@code (?:...)}).
	 */
	@Value("${org.coldis.configuration.resources.static.hashed.file-name}")
	private String hashedFileNamePattern;

	/**
	 * Deepest folder level a hashed static resource is looked for at (0: only at
	 * the root).
	 */
	@Value("${org.coldis.configuration.resources.static.hashed.maximum-depth:4}")
	private Integer hashedMaximumDepth;

	/** Gets if the environment is production. */
	public boolean isProductionEnvironment() {
		return "production".equalsIgnoreCase(this.environment);
	}

	/**
	 * Gets the cache control of static resources without a hashed name.
	 *
	 * @return The cache control of static resources without a hashed name.
	 */
	public CacheControl getCacheControl() {
		return this.cacheDuration.isPositive() ? CacheControl.maxAge(this.cacheDuration).cachePublic() : CacheControl.noCache();
	}

	/**
	 * Gets if hashed static resources are cached for long.
	 *
	 * @return If hashed static resources are cached for long.
	 */
	public boolean isHashedCacheEnabled() {
		return this.hashedCacheDuration.isPositive();
	}

	/**
	 * Gets the cache control of static resources with a hashed name.
	 *
	 * @return The cache control of static resources with a hashed name.
	 */
	public CacheControl getHashedCacheControl() {
		return CacheControl.maxAge(this.hashedCacheDuration).cachePublic().immutable();
	}

	/**
	 * Gets the path patterns of hashed static resources: the hashed file name at
	 * the root and under each folder level up to the maximum depth (a path pattern
	 * cannot have a regular expression after {@code **}).
	 *
	 * @return                          The path patterns of hashed static resources.
	 * @throws IllegalArgumentException If the maximum depth is negative.
	 */
	public String[] getHashedPathPatterns() {
		if (this.hashedMaximumDepth < 0) {
			throw new IllegalArgumentException(
					"org.coldis.configuration.resources.static.hashed.maximum-depth must not be negative: " + this.hashedMaximumDepth);
		}
		final String fileNameSegment = "{hashedFileName:" + this.hashedFileNamePattern + "}";
		return IntStream.rangeClosed(0, this.hashedMaximumDepth).mapToObj(depth -> "/" + "*/".repeat(depth) + fileNameSegment)
				.toArray(String[]::new);
	}

	/**
	 * Validates the configuration at startup, whether the hashed cache is on or
	 * not: a negative maximum depth, or a file name pattern with a capturing
	 * group (the path pattern would fail on every request), fails naming the
	 * property.
	 *
	 * @throws IllegalArgumentException If the configuration is invalid.
	 */
	@PostConstruct
	public void validate() {
		if (Pattern.compile(this.hashedFileNamePattern).matcher("").groupCount() != 0) {
			throw new IllegalArgumentException(
					"org.coldis.configuration.resources.static.hashed.file-name must only have non-capturing groups: " + this.hashedFileNamePattern);
		}
		this.getHashedPathPatterns();
	}

	/**
	 * Registers the filter that keeps cookies off hashed static resources (only
	 * while they are cached for long).
	 *
	 * @return The filter registration.
	 */
	@Bean
	public FilterRegistrationBean<HashedStaticResourceCookieFilter> hashedStaticResourceCookieFilter() {
		final FilterRegistrationBean<HashedStaticResourceCookieFilter> registration = new FilterRegistrationBean<>(
				new HashedStaticResourceCookieFilter(this.isHashedCacheEnabled() ? this.getHashedPathPatterns() : new String[] {}));
		registration.setOrder(StaticResourceConfiguration.COOKIE_FILTER_ORDER);
		registration.setDispatcherTypes(EnumSet.allOf(DispatcherType.class));
		return registration;
	}

	/**
	 * Adds resource handlers for static resources. The hashed path patterns are
	 * more specific than {@code /**}, so they take hashed files first.
	 *
	 * @param registry Resource handler registry.
	 */
	@Override
	public void addResourceHandlers(
			final ResourceHandlerRegistry registry) {
		if (this.isHashedCacheEnabled()) {
			registry.addResourceHandler(this.getHashedPathPatterns()).addResourceLocations(StaticResourceConfiguration.RESOURCE_LOCATIONS)
					.setCacheControl(this.getHashedCacheControl()).resourceChain(this.isProductionEnvironment());
		}
		registry.addResourceHandler(StaticResourceConfiguration.ALL_RESOURCES_PATH_PATTERN)
				.addResourceLocations(StaticResourceConfiguration.RESOURCE_LOCATIONS).setCacheControl(this.getCacheControl())
				.resourceChain(this.isProductionEnvironment());
	}

}
