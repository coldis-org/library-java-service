package org.coldis.library.service.jms;

import java.time.Duration;

import org.coldis.library.model.RetriableIn;

/**
 * Settings of the retry in reschedule of the JMS listener adapter
 * ({@link ExtendedMessagingMessageListenerAdapter}): a queue message whose
 * handler fails with a {@link RetriableIn} retry in above {@code threshold}
 * (typically a downstream throttle answer with a long Retry-After) is sent
 * again to its queue with a scheduled delivery, instead of being rolled back
 * to the broker redelivery, whose attempts would run out (and dead-letter the
 * message) long before such a retry in. Read on use, so a change applies to
 * the next failure.
 */
public class JmsRetryInRescheduleProperties {

	/**
	 * Default threshold: the core default retry in of business exceptions, so
	 * those keep the broker redelivery.
	 */
	public static final Duration DEFAULT_THRESHOLD = Duration.ofSeconds(30);

	/**
	 * Default maximum delay of one reschedule.
	 */
	public static final Duration DEFAULT_MAXIMUM_DELAY = Duration.ofHours(1);

	/**
	 * Default maximum reschedules of a message (30 hours at the default maximum
	 * delay).
	 */
	public static final long DEFAULT_MAXIMUM_RESCHEDULES = 30L;

	/**
	 * If messages are rescheduled (default true).
	 */
	private Boolean enabled;

	/**
	 * Retry in above which a message is rescheduled (default 30 seconds).
	 */
	private Duration threshold;

	/**
	 * Maximum delay of one reschedule (default 1 hour): the message is delivered
	 * again after the smaller of the retry in and this delay.
	 */
	private Duration maximumDelay;

	/**
	 * Maximum reschedules of a message (default
	 * {@value #DEFAULT_MAXIMUM_RESCHEDULES}); a message rescheduled that many
	 * times follows the broker redelivery.
	 */
	private Long maximumReschedules;

	/**
	 * Gets the enabled.
	 *
	 * @return The enabled.
	 */
	public Boolean getEnabled() {
		this.enabled = (this.enabled == null ? true : this.enabled);
		return this.enabled;
	}

	/**
	 * Sets the enabled.
	 *
	 * @param enabled New enabled.
	 */
	public void setEnabled(
			final Boolean enabled) {
		this.enabled = enabled;
	}

	/**
	 * Gets the threshold.
	 *
	 * @return The threshold.
	 */
	public Duration getThreshold() {
		this.threshold = (this.threshold == null ? JmsRetryInRescheduleProperties.DEFAULT_THRESHOLD : this.threshold);
		return this.threshold;
	}

	/**
	 * Sets the threshold.
	 *
	 * @param threshold New threshold.
	 */
	public void setThreshold(
			final Duration threshold) {
		this.threshold = threshold;
	}

	/**
	 * Gets the maximumDelay.
	 *
	 * @return The maximumDelay.
	 */
	public Duration getMaximumDelay() {
		this.maximumDelay = (this.maximumDelay == null ? JmsRetryInRescheduleProperties.DEFAULT_MAXIMUM_DELAY : this.maximumDelay);
		return this.maximumDelay;
	}

	/**
	 * Sets the maximumDelay.
	 *
	 * @param maximumDelay New maximumDelay.
	 */
	public void setMaximumDelay(
			final Duration maximumDelay) {
		this.maximumDelay = maximumDelay;
	}

	/**
	 * Gets the maximumReschedules.
	 *
	 * @return The maximumReschedules.
	 */
	public Long getMaximumReschedules() {
		this.maximumReschedules = (this.maximumReschedules == null ? JmsRetryInRescheduleProperties.DEFAULT_MAXIMUM_RESCHEDULES : this.maximumReschedules);
		return this.maximumReschedules;
	}

	/**
	 * Sets the maximumReschedules.
	 *
	 * @param maximumReschedules New maximumReschedules.
	 */
	public void setMaximumReschedules(
			final Long maximumReschedules) {
		this.maximumReschedules = maximumReschedules;
	}

	/**
	 * If a failure with a retry in should be rescheduled: enabled, with a positive
	 * maximum delay and at least one reschedule allowed, and the retry in above
	 * the threshold.
	 *
	 * @param  retryIn Retry in of the failure (may be null).
	 * @return         If the failure should be rescheduled.
	 */
	public boolean shouldReschedule(
			final Duration retryIn) {
		return this.getEnabled() && (retryIn != null) && (retryIn.compareTo(this.getThreshold()) > 0) && this.getMaximumDelay().isPositive()
				&& (this.getMaximumReschedules() > 0);
	}

}
