package org.coldis.library.test.service.jms;

import java.time.Duration;

import org.coldis.library.service.jms.JmsRetryInRescheduleProperties;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Retry in reschedule decision ({@link JmsRetryInRescheduleProperties}): the
 * defaults, the strict threshold and each off switch.
 */
@DisplayName("JMS retry in reschedule properties")
public class JmsRetryInReschedulePropertiesUnitTest {

	/**
	 * Tests the defaults and the strict threshold.
	 */
	@Test
	@DisplayName("By default a retry in strictly above 30 s is rescheduled; 30 s, less or none is not")
	public void testDefaults() {
		final JmsRetryInRescheduleProperties properties = new JmsRetryInRescheduleProperties();
		Assertions.assertTrue(properties.getEnabled());
		Assertions.assertEquals(Duration.ofSeconds(30), properties.getThreshold());
		Assertions.assertEquals(Duration.ofHours(1), properties.getMaximumDelay());
		Assertions.assertEquals(30L, properties.getMaximumReschedules());
		Assertions.assertTrue(properties.shouldReschedule(Duration.ofSeconds(31)));
		Assertions.assertTrue(properties.shouldReschedule(Duration.ofHours(23)));
		Assertions.assertFalse(properties.shouldReschedule(Duration.ofSeconds(30)));
		Assertions.assertFalse(properties.shouldReschedule(Duration.ofSeconds(1)));
		Assertions.assertFalse(properties.shouldReschedule(null));
	}

	/**
	 * Tests each off switch.
	 */
	@Test
	@DisplayName("Disabled, a non-positive maximum delay or zero maximum reschedules turn it off")
	public void testOffSwitches() {
		final JmsRetryInRescheduleProperties disabled = new JmsRetryInRescheduleProperties();
		disabled.setEnabled(false);
		Assertions.assertFalse(disabled.shouldReschedule(Duration.ofHours(23)));
		final JmsRetryInRescheduleProperties noDelay = new JmsRetryInRescheduleProperties();
		noDelay.setMaximumDelay(Duration.ZERO);
		Assertions.assertFalse(noDelay.shouldReschedule(Duration.ofHours(23)));
		final JmsRetryInRescheduleProperties negativeDelay = new JmsRetryInRescheduleProperties();
		negativeDelay.setMaximumDelay(Duration.ofSeconds(-1));
		Assertions.assertFalse(negativeDelay.shouldReschedule(Duration.ofHours(23)));
		final JmsRetryInRescheduleProperties noReschedules = new JmsRetryInRescheduleProperties();
		noReschedules.setMaximumReschedules(0L);
		Assertions.assertFalse(noReschedules.shouldReschedule(Duration.ofHours(23)));
		final JmsRetryInRescheduleProperties lowerThreshold = new JmsRetryInRescheduleProperties();
		lowerThreshold.setThreshold(Duration.ofSeconds(5));
		Assertions.assertTrue(lowerThreshold.shouldReschedule(Duration.ofSeconds(6)));
	}

}
