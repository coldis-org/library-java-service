package org.coldis.library.service.throttle;

import java.time.Duration;

import org.coldis.library.service.jms.JmsSynchronizedSendThrottle;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * JMS send throttle synchronized across instances, on the
 * {@link SynchronizedThrottle} (throttle {@value #THROTTLE_NAME}): the sends of
 * messages that ask for it ({@code JmsMessage.throttleSynchronized}, or the
 * {@code org.coldis.library.service.jms.send-throttle.synchronized} default)
 * are throttled across the instances that share the throttle's table.
 *
 * Inherits the synchronized throttle's guarantees and limits: another instance
 * learns of a send within about one synchronization interval, it keeps
 * throttling locally when the database is unavailable, and a release after the
 * run was pushed is local only. So it reduces repeated sends of a key across
 * instances; it does not make them impossible. Only for the triggers the send
 * throttle is meant for (a later trigger follows, the consumer re-reads current
 * state).
 */
@Component
@ConditionalOnProperty(
		name = SynchronizedThrottleProperties.ENABLED_PROPERTY,
		havingValue = "true",
		matchIfMissing = true
)
public class SynchronizedJmsSendThrottle implements JmsSynchronizedSendThrottle {

	/**
	 * Throttle name of the JMS sends.
	 */
	public static final String THROTTLE_NAME = "jms-send";

	/**
	 * Shortest interval the synchronized throttle takes.
	 */
	private static final Duration MINIMUM_INTERVAL = Duration.ofMillis(1);

	/**
	 * Synchronized throttle.
	 */
	private final SynchronizedThrottle synchronizedThrottle;

	/**
	 * Creates the JMS send throttle.
	 *
	 * @param synchronizedThrottle Synchronized throttle.
	 */
	public SynchronizedJmsSendThrottle(
			final SynchronizedThrottle synchronizedThrottle) {
		this.synchronizedThrottle = synchronizedThrottle;
	}

	/**
	 * @see org.coldis.library.service.jms.JmsSynchronizedSendThrottle#tryAcquire(java.lang.String,
	 *      java.time.Duration)
	 */
	@Override
	public Reservation tryAcquire(
			final String key,
			final Duration interval) {
		final SynchronizedThrottleReservation reservation = this.synchronizedThrottle.tryAcquire(SynchronizedJmsSendThrottle.THROTTLE_NAME, key,
				(interval.compareTo(SynchronizedJmsSendThrottle.MINIMUM_INTERVAL) < 0 ? SynchronizedJmsSendThrottle.MINIMUM_INTERVAL : interval));
		return (reservation == null ? null : () -> this.synchronizedThrottle.release(reservation));
	}

}
