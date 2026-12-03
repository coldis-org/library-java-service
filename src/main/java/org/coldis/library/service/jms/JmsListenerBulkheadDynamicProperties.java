package org.coldis.library.service.jms;

import java.time.Duration;

import org.coldis.library.thread.CpuLimits;

/**
 * Settings of the dynamic limit of a JMS listener bulkhead group (see
 * {@link JmsListenerBulkheadDynamicLimit}): the limit follows the CPU
 * throttling of the process's cgroup, between a minimum and a maximum per CPU.
 * It applies only when the group's {@code max-in-flight} is not set (an
 * explicit limit stays fixed). Ratios are {@code double}s, compared once per
 * window: they are controller settings, not business values.
 */
public class JmsListenerBulkheadDynamicProperties {

	/**
	 * Default minimum handlers per CPU.
	 */
	public static final double DEFAULT_MIN_IN_FLIGHT_CPU_MULTIPLIER = 1D;

	/**
	 * Default share of the CPU quota periods (cgroup {@code nr_periods}) in which
	 * the process was throttled from which a window is throttled.
	 */
	public static final double DEFAULT_THROTTLED_RATIO = 0.1D;

	/**
	 * Default factor a throttled window multiplies the limit by.
	 */
	public static final double DEFAULT_DECREASE_FACTOR = 0.75D;

	/**
	 * Default window.
	 */
	public static final Duration DEFAULT_WINDOW = Duration.ofSeconds(5);

	/**
	 * If the limit is dynamic (default true). Read on every window: false
	 * restores the static limit at once.
	 */
	private Boolean enabled;

	/**
	 * Minimum handlers per CPU ({@link CpuLimits}); default
	 * {@value #DEFAULT_MIN_IN_FLIGHT_CPU_MULTIPLIER}. Without a dynamic maximum it
	 * is capped at the static limit, so a static limit below it is never raised.
	 */
	private Double minInFlightCpuMultiplier;

	/**
	 * Maximum handlers per CPU ({@link CpuLimits}). Unset: the static limit of
	 * the group ({@code max-in-flight-cpu-multiplier}, or its default), so the
	 * dynamic limit never runs more handlers than the static one would.
	 */
	private Double maxInFlightCpuMultiplier;

	/**
	 * Share of the CPU quota periods (cgroup {@code nr_periods}, 0 to 1) in which
	 * the process was throttled from which a window counts as throttled; default {@value #DEFAULT_THROTTLED_RATIO}.
	 */
	private Double throttledRatio;

	/**
	 * Factor (between 0 and 1, exclusive) a throttled window multiplies the limit
	 * by; default {@value #DEFAULT_DECREASE_FACTOR}.
	 */
	private Double decreaseFactor;

	/**
	 * Window over which throttling and demand are measured before the limit
	 * changes; default 5 seconds.
	 */
	private Duration window;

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
	 * Gets the minInFlightCpuMultiplier.
	 *
	 * @return The minInFlightCpuMultiplier.
	 */
	public Double getMinInFlightCpuMultiplier() {
		this.minInFlightCpuMultiplier = (this.minInFlightCpuMultiplier == null ? JmsListenerBulkheadDynamicProperties.DEFAULT_MIN_IN_FLIGHT_CPU_MULTIPLIER
				: this.minInFlightCpuMultiplier);
		return this.minInFlightCpuMultiplier;
	}

	/**
	 * Sets the minInFlightCpuMultiplier.
	 *
	 * @param minInFlightCpuMultiplier New minInFlightCpuMultiplier.
	 */
	public void setMinInFlightCpuMultiplier(
			final Double minInFlightCpuMultiplier) {
		this.minInFlightCpuMultiplier = minInFlightCpuMultiplier;
	}

	/**
	 * Gets the maxInFlightCpuMultiplier.
	 *
	 * @return The maxInFlightCpuMultiplier (null: the static limit).
	 */
	public Double getMaxInFlightCpuMultiplier() {
		return this.maxInFlightCpuMultiplier;
	}

	/**
	 * Sets the maxInFlightCpuMultiplier.
	 *
	 * @param maxInFlightCpuMultiplier New maxInFlightCpuMultiplier.
	 */
	public void setMaxInFlightCpuMultiplier(
			final Double maxInFlightCpuMultiplier) {
		this.maxInFlightCpuMultiplier = maxInFlightCpuMultiplier;
	}

	/**
	 * Gets the throttledRatio.
	 *
	 * @return The throttledRatio.
	 */
	public Double getThrottledRatio() {
		this.throttledRatio = (this.throttledRatio == null ? JmsListenerBulkheadDynamicProperties.DEFAULT_THROTTLED_RATIO : this.throttledRatio);
		return this.throttledRatio;
	}

	/**
	 * Sets the throttledRatio.
	 *
	 * @param throttledRatio New throttledRatio.
	 */
	public void setThrottledRatio(
			final Double throttledRatio) {
		this.throttledRatio = throttledRatio;
	}

	/**
	 * Gets the decreaseFactor.
	 *
	 * @return The decreaseFactor.
	 */
	public Double getDecreaseFactor() {
		this.decreaseFactor = (this.decreaseFactor == null ? JmsListenerBulkheadDynamicProperties.DEFAULT_DECREASE_FACTOR : this.decreaseFactor);
		return this.decreaseFactor;
	}

	/**
	 * Sets the decreaseFactor.
	 *
	 * @param decreaseFactor New decreaseFactor.
	 */
	public void setDecreaseFactor(
			final Double decreaseFactor) {
		this.decreaseFactor = decreaseFactor;
	}

	/**
	 * Gets the window.
	 *
	 * @return The window.
	 */
	public Duration getWindow() {
		this.window = (this.window == null ? JmsListenerBulkheadDynamicProperties.DEFAULT_WINDOW : this.window);
		return this.window;
	}

	/**
	 * Sets the window.
	 *
	 * @param window New window.
	 */
	public void setWindow(
			final Duration window) {
		this.window = window;
	}

}
