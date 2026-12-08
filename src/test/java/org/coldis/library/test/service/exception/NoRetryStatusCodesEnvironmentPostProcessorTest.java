package org.coldis.library.test.service.exception;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.coldis.library.exception.BusinessException;
import org.coldis.library.model.SimpleMessage;
import org.coldis.library.service.exception.NoRetryStatusCodesEnvironmentPostProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.boot.DefaultBootstrapContext;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.boot.env.EnvironmentPostProcessorsFactory;
import org.springframework.boot.logging.DeferredLogs;
import org.springframework.mock.env.MockEnvironment;

/**
 * {@link NoRetryStatusCodesEnvironmentPostProcessor}: sets the core status codes
 * whose business exceptions get no default retry in from the property. The core
 * set is process-wide, so each test puts the default back.
 */
@Isolated
@DisplayName("No retry status codes environment post-processor")
public class NoRetryStatusCodesEnvironmentPostProcessorTest {

	/**
	 * Test message.
	 */
	private static final SimpleMessage MESSAGE = new SimpleMessage("test.error", "Test error.");

	/**
	 * Puts the default status codes back.
	 */
	@AfterEach
	public void restoreNoRetryStatusCodes() {
		BusinessException.setNoRetryStatusCodes(null);
	}

	/**
	 * Applies the post-processor to an environment.
	 *
	 * @param environment Environment.
	 */
	private static void postProcess(
			final MockEnvironment environment) {
		new NoRetryStatusCodesEnvironmentPostProcessor(new DeferredLogs()).postProcessEnvironment(environment, null);
	}

	/**
	 * Tests that the property overrides the set.
	 */
	@Test
	@DisplayName("The property replaces the default 400,404; empty means none; unset keeps the current set")
	public void testPropertyOverridesSet() {
		// Step 1: unset keeps the default.
		NoRetryStatusCodesEnvironmentPostProcessorTest.postProcess(new MockEnvironment());
		Assertions.assertEquals(Set.of(400, 404), BusinessException.getNoRetryStatusCodes());
		// Step 2: the property replaces the set (spaces and empty entries ignored).
		NoRetryStatusCodesEnvironmentPostProcessorTest.postProcess(
				new MockEnvironment().withProperty(NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY, " 400, 409 ,422,"));
		Assertions.assertEquals(Set.of(400, 409, 422), BusinessException.getNoRetryStatusCodes());
		Assertions.assertNull(new BusinessException(NoRetryStatusCodesEnvironmentPostProcessorTest.MESSAGE, 409).getRetryIn());
		Assertions.assertEquals(Duration.ofSeconds(30), new BusinessException(NoRetryStatusCodesEnvironmentPostProcessorTest.MESSAGE, 404).getRetryIn());
		// Step 3: unset keeps the set in place.
		NoRetryStatusCodesEnvironmentPostProcessorTest.postProcess(new MockEnvironment());
		Assertions.assertEquals(Set.of(400, 409, 422), BusinessException.getNoRetryStatusCodes());
		// Step 4: empty means none.
		NoRetryStatusCodesEnvironmentPostProcessorTest.postProcess(
				new MockEnvironment().withProperty(NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY, ""));
		Assertions.assertEquals(Set.of(), BusinessException.getNoRetryStatusCodes());
		Assertions.assertEquals(Duration.ofSeconds(30), new BusinessException(NoRetryStatusCodesEnvironmentPostProcessorTest.MESSAGE).getRetryIn());
	}

	/**
	 * Tests that an invalid status code fails the startup.
	 */
	@Test
	@DisplayName("An entry that is not an HTTP status code (not an integer, or out of 100 to 599) fails and leaves the set as it was")
	public void testInvalidStatusCode() {
		NoRetryStatusCodesEnvironmentPostProcessorTest.postProcess(
				new MockEnvironment().withProperty(NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY, "409"));
		Assertions.assertThrows(IllegalArgumentException.class, () -> NoRetryStatusCodesEnvironmentPostProcessorTest.postProcess(
				new MockEnvironment().withProperty(NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY, "400,not-found")));
		Assertions.assertThrows(IllegalArgumentException.class, () -> NoRetryStatusCodesEnvironmentPostProcessorTest.postProcess(
				new MockEnvironment().withProperty(NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY, "400,4040")));
		Assertions.assertThrows(IllegalArgumentException.class, () -> NoRetryStatusCodesEnvironmentPostProcessorTest.postProcess(
				new MockEnvironment().withProperty(NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY, "99")));
		Assertions.assertEquals(Set.of(409), BusinessException.getNoRetryStatusCodes());
		// The range edges are accepted.
		NoRetryStatusCodesEnvironmentPostProcessorTest.postProcess(
				new MockEnvironment().withProperty(NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY, "100,599"));
		Assertions.assertEquals(Set.of(100, 599), BusinessException.getNoRetryStatusCodes());
	}

	/**
	 * Tests that Spring Boot runs the post-processor after the config data.
	 */
	@Test
	@DisplayName("Registered in spring.factories, after the config data")
	public void testRegisteredAfterConfigData() {
		final List<EnvironmentPostProcessor> postProcessors = EnvironmentPostProcessorsFactory
				.fromSpringFactories(NoRetryStatusCodesEnvironmentPostProcessorTest.class.getClassLoader())
				.getEnvironmentPostProcessors(new DeferredLogs(), new DefaultBootstrapContext());
		final List<Class<?>> postProcessorClasses = postProcessors.stream().<Class<?>>map(Object::getClass).toList();
		final int configDataIndex = postProcessorClasses.indexOf(ConfigDataEnvironmentPostProcessor.class);
		final int noRetryStatusCodesIndex = postProcessorClasses.indexOf(NoRetryStatusCodesEnvironmentPostProcessor.class);
		Assertions.assertTrue(configDataIndex >= 0);
		Assertions.assertTrue(noRetryStatusCodesIndex > configDataIndex);
	}

}
