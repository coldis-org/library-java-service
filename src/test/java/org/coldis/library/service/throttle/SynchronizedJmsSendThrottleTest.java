package org.coldis.library.service.throttle;

import java.time.Duration;

import org.coldis.library.service.jms.JmsSynchronizedSendThrottle;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * JMS send throttle on the synchronized throttle (local only here: no
 * persistence).
 */
public class SynchronizedJmsSendThrottleTest {

	/**
	 * Creates the JMS send throttle on a local-only synchronized throttle.
	 *
	 * @return The JMS send throttle.
	 */
	private static SynchronizedJmsSendThrottle createThrottle() {
		final SynchronizedThrottleProperties properties = new SynchronizedThrottleProperties();
		properties.setPersistenceEnabled(false);
		return new SynchronizedJmsSendThrottle(new SynchronizedThrottle(properties, null));
	}

	/**
	 * Tests that a key is acquired once per interval, and released keys may be
	 * acquired again.
	 */
	@Test
	@DisplayName("A key is acquired once per interval, and again after a release")
	public void testAcquiresOncePerIntervalAndAfterARelease() {
		final SynchronizedJmsSendThrottle throttle = SynchronizedJmsSendThrottleTest.createThrottle();
		final JmsSynchronizedSendThrottle.Reservation reservation = throttle.tryAcquire("destination\u0000key", Duration.ofMinutes(1));
		Assertions.assertNotNull(reservation);
		Assertions.assertNull(throttle.tryAcquire("destination\u0000key", Duration.ofMinutes(1)));
		Assertions.assertNotNull(throttle.tryAcquire("destination\u0000other", Duration.ofMinutes(1)));

		reservation.release();
		Assertions.assertNotNull(throttle.tryAcquire("destination\u0000key", Duration.ofMinutes(1)));
	}

	/**
	 * Tests that an interval below the throttle's minimum is raised to it rather
	 * than rejected.
	 */
	@Test
	@DisplayName("An interval below 1 ms is raised to 1 ms")
	public void testSubMillisecondIntervalIsRaised() {
		final SynchronizedJmsSendThrottle throttle = SynchronizedJmsSendThrottleTest.createThrottle();
		// Without the raise, the synchronized throttle rejects the interval (IllegalArgumentException).
		// The raised 1 ms itself is not asserted: the throttle runs on wall-clock millis, so a second
		// call may already be past it.
		Assertions.assertNotNull(throttle.tryAcquire("destination\u0000key", Duration.ofNanos(10)));
	}

	/**
	 * Tests the synchronization interval default.
	 */
	@Test
	@DisplayName("The synchronization interval defaults to 10 seconds")
	public void testSynchronizationIntervalDefault() {
		Assertions.assertEquals(Duration.ofSeconds(10), new SynchronizedThrottleProperties().getSynchronizationInterval());
	}

}
