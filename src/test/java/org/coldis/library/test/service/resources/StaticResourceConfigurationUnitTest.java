package org.coldis.library.test.service.resources;

import java.time.Duration;

import org.coldis.library.service.resources.StaticResourceConfiguration;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.CacheControl;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Static resource configuration properties, without a Spring context: the
 * switches that turn the hashed cache off or bring back a cache for the other
 * static files, and the hashed path patterns per depth.
 */
@DisplayName("Static resource configuration")
public class StaticResourceConfigurationUnitTest {

	/**
	 * Hashed file name pattern of the tests.
	 */
	private static final String FILE_NAME_PATTERN = "[0-9a-f]{16,}\\.js";

	/**
	 * Creates a configuration.
	 *
	 * @param  cacheDuration       Cache of the other static resources.
	 * @param  hashedCacheDuration Cache of the hashed static resources.
	 * @param  hashedMaximumDepth  Maximum depth of hashed static resources.
	 * @return                     The configuration.
	 */
	private StaticResourceConfiguration createConfiguration(
			final Duration cacheDuration,
			final Duration hashedCacheDuration,
			final Integer hashedMaximumDepth) {
		final StaticResourceConfiguration configuration = new StaticResourceConfiguration();
		ReflectionTestUtils.setField(configuration, "cacheDuration", cacheDuration);
		ReflectionTestUtils.setField(configuration, "hashedCacheDuration", hashedCacheDuration);
		ReflectionTestUtils.setField(configuration, "hashedFileNamePattern", StaticResourceConfigurationUnitTest.FILE_NAME_PATTERN);
		ReflectionTestUtils.setField(configuration, "hashedMaximumDepth", hashedMaximumDepth);
		return configuration;
	}

	/**
	 * A positive cache for the other static files brings back a public cache with
	 * that maximum age; zero revalidates them.
	 */
	@Test
	@DisplayName("Other files: positive cache is public, zero is no-cache")
	public void testOtherFilesCacheControl() {
		Assertions.assertEquals(CacheControl.maxAge(Duration.ofDays(30)).cachePublic().getHeaderValue(),
				this.createConfiguration(Duration.ofDays(30), Duration.ofDays(365), 4).getCacheControl().getHeaderValue());
		Assertions.assertEquals(CacheControl.noCache().getHeaderValue(),
				this.createConfiguration(Duration.ZERO, Duration.ofDays(365), 4).getCacheControl().getHeaderValue());
	}

	/**
	 * A zero hashed cache turns the hashed handler off; a positive one is public
	 * and immutable.
	 */
	@Test
	@DisplayName("Hashed files: zero turns the long cache off")
	public void testHashedCacheSwitch() {
		Assertions.assertFalse(this.createConfiguration(Duration.ZERO, Duration.ZERO, 4).isHashedCacheEnabled());
		final StaticResourceConfiguration enabled = this.createConfiguration(Duration.ZERO, Duration.ofDays(365), 4);
		Assertions.assertTrue(enabled.isHashedCacheEnabled());
		Assertions.assertEquals("max-age=31536000, public, immutable", enabled.getHashedCacheControl().getHeaderValue());
	}

	/**
	 * One path pattern per depth, from the root to the maximum depth; a negative
	 * depth is refused with the property name.
	 */
	@Test
	@DisplayName("Hashed path patterns cover depths 0 to the maximum")
	public void testHashedPathPatterns() {
		final String fileNameSegment = "{hashedFileName:" + StaticResourceConfigurationUnitTest.FILE_NAME_PATTERN + "}";
		Assertions.assertArrayEquals(new String[] { "/" + fileNameSegment }, this.createConfiguration(Duration.ZERO, Duration.ofDays(365), 0).getHashedPathPatterns());
		Assertions.assertArrayEquals(new String[] { "/" + fileNameSegment, "/*/" + fileNameSegment, "/*/*/" + fileNameSegment },
				this.createConfiguration(Duration.ZERO, Duration.ofDays(365), 2).getHashedPathPatterns());
		final IllegalArgumentException exception = Assertions.assertThrows(IllegalArgumentException.class,
				() -> this.createConfiguration(Duration.ZERO, Duration.ofDays(365), -1).getHashedPathPatterns());
		Assertions.assertTrue(exception.getMessage().contains("hashed.maximum-depth"), exception.getMessage());
	}

	/**
	 * Startup validation refuses a negative depth even with the hashed cache off,
	 * and a file name pattern with a capturing group.
	 */
	@Test
	@DisplayName("Startup validation refuses invalid configuration")
	public void testValidate() {
		Assertions.assertThrows(IllegalArgumentException.class, () -> this.createConfiguration(Duration.ZERO, Duration.ZERO, -1).validate());
		final StaticResourceConfiguration capturing = this.createConfiguration(Duration.ZERO, Duration.ofDays(365), 4);
		ReflectionTestUtils.setField(capturing, "hashedFileNamePattern", "[0-9a-f]{16,}\\.(js|css)");
		final IllegalArgumentException exception = Assertions.assertThrows(IllegalArgumentException.class, capturing::validate);
		Assertions.assertTrue(exception.getMessage().contains("hashed.file-name"), exception.getMessage());
		this.createConfiguration(Duration.ZERO, Duration.ofDays(365), 4).validate();
	}

}
