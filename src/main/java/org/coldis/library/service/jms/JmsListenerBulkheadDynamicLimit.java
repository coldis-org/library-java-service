package org.coldis.library.service.jms;

import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

import org.coldis.library.service.cpu.CpuThrottlingReader;
import org.coldis.library.thread.CpuLimits;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Limit of a JMS listener bulkhead group that follows the CPU throttling of the
 * process's cgroup (see {@code doc/jms-listener-bulkhead.md}). It is the
 * supplier the group's {@link JmsListenerBulkhead} reads on every acquire, so
 * reading it is a volatile read; the limit is recomputed by
 * {@link #update(int, int)}, which one background thread calls about once a
 * second, off the bulkhead's lock.
 * <p>
 * Each call records whether JMS used its limit (handlers at the limit, or
 * consumers waiting) and whether consumers waited. At the end of each window
 * it reads the cgroup's throttling counters and, from the share of the
 * window's CPU quota periods (cgroup {@code nr_periods}) in which the process was
 * throttled:
 * <ul>
 * <li>throttled (at least {@code throttled-ratio}) while JMS used its limit:
 * multiplies the limit by {@code decrease-factor} (at least one less);</li>
 * <li>not throttled while consumers waited: raises it by its square root;</li>
 * <li>otherwise, or without throttling data (no cgroup quota, an idle cgroup,
 * the first window): keeps it.</li>
 * </ul>
 * Throttling while JMS did not use its limit comes from other work (requests,
 * batches): lowering the JMS limit would not relieve it, so the limit is kept.
 * The limit stays between {@code min-in-flight-cpu-multiplier} and
 * {@code max-in-flight-cpu-multiplier} times the CPUs (the maximum defaults to
 * the static limit), and starts at the static limit.
 * <p>
 * The limit is dynamic only while {@code dynamic.enabled} is true, the group
 * has no explicit {@code max-in-flight} and its static limit exists; otherwise
 * the static limit (or no limit) is supplied, as before, and the dynamic state
 * restarts from the static limit when it applies again.
 */
public class JmsListenerBulkheadDynamicLimit implements IntSupplier {

	/**
	 * Logger.
	 */
	private static final Logger LOGGER = LoggerFactory.getLogger(JmsListenerBulkheadDynamicLimit.class);

	/**
	 * Group.
	 */
	private final String group;

	/**
	 * Group settings (read live).
	 */
	private final JmsListenerBulkheadGroupProperties groupProperties;

	/**
	 * CPU throttling reader.
	 */
	private final CpuThrottlingReader throttlingReader;

	/**
	 * CPU limits.
	 */
	private final CpuLimits cpuLimits;

	/**
	 * Clock, in nanoseconds.
	 */
	private final LongSupplier nanoClock;

	/**
	 * Current dynamic limit; 0 while the limit is not dynamic or not computed
	 * yet.
	 */
	private volatile int dynamicMaxInFlight;

	/**
	 * Share of throttled periods of the last window; null when unknown.
	 */
	private volatile Double lastThrottledRatio;

	/**
	 * If a window is running. Updater thread only.
	 */
	private boolean isWindowStarted;

	/**
	 * End of the running window. Updater thread only.
	 */
	private long windowEndNanos;

	/**
	 * Throttling counters at the start of the running window (null when
	 * unavailable). Updater thread only.
	 */
	private CpuThrottlingReader.Counters windowStartCounters;

	/**
	 * If JMS used its limit during the running window. Updater thread only.
	 */
	private boolean hasReachedLimitInWindow;

	/**
	 * If consumers waited during the running window. Updater thread only.
	 */
	private boolean hasWaitingConsumersInWindow;

	/**
	 * Constructor.
	 *
	 * @param group            Group.
	 * @param groupProperties  Group settings (read live).
	 * @param throttlingReader CPU throttling reader.
	 * @param cpuLimits        CPU limits.
	 * @param nanoClock        Clock, in nanoseconds.
	 */
	public JmsListenerBulkheadDynamicLimit(
			final String group,
			final JmsListenerBulkheadGroupProperties groupProperties,
			final CpuThrottlingReader throttlingReader,
			final CpuLimits cpuLimits,
			final LongSupplier nanoClock) {
		this.group = Objects.requireNonNull(group);
		this.groupProperties = Objects.requireNonNull(groupProperties);
		this.throttlingReader = Objects.requireNonNull(throttlingReader);
		this.cpuLimits = Objects.requireNonNull(cpuLimits);
		this.nanoClock = Objects.requireNonNull(nanoClock);
	}

	/**
	 * If the limit is dynamic now: enabled, no explicit {@code max-in-flight},
	 * and a static limit.
	 *
	 * @return If the limit is dynamic.
	 */
	public boolean isDynamic() {
		final Integer explicitMaxInFlight = this.groupProperties.getMaxInFlight();
		return this.groupProperties.getDynamic().getEnabled() && ((explicitMaxInFlight == null) || (explicitMaxInFlight <= 0))
				&& (this.groupProperties.getActualMaxInFlight() != null);
	}

	/**
	 * Gets the minimum of the dynamic limit: {@code min-in-flight-cpu-multiplier}
	 * per CPU, capped at the static limit unless a dynamic maximum is set (so a
	 * static limit below the minimum is never raised), and never below the
	 * reserved permits plus one shared permit (the bulkhead's own floor).
	 *
	 * @param  staticMaxInFlight Static limit.
	 * @return                   The minimum (at least 1).
	 */
	private int getMinimum(
			final int staticMaxInFlight) {
		final JmsListenerBulkheadDynamicProperties settings = this.groupProperties.getDynamic();
		final int totalReservedPermits = this.groupProperties.getReserved().values().stream()
				.mapToInt(reservation -> Objects.requireNonNullElse(reservation.getPermits(), 0)).sum();
		final int configuredMinimum = this.cpuLimits.resolve(settings.getMinInFlightCpuMultiplier());
		return Math.max(totalReservedPermits + 1,
				(settings.getMaxInFlightCpuMultiplier() == null ? Math.min(configuredMinimum, staticMaxInFlight) : configuredMinimum));
	}

	/**
	 * Gets the maximum of the dynamic limit.
	 *
	 * @param  staticMaxInFlight Static limit.
	 * @param  minimum           Minimum.
	 * @return                   The maximum (at least the minimum).
	 */
	private int getMaximum(
			final int staticMaxInFlight,
			final int minimum) {
		final Double maximumMultiplier = this.groupProperties.getDynamic().getMaxInFlightCpuMultiplier();
		return Math.max(minimum, (maximumMultiplier == null ? staticMaxInFlight : this.cpuLimits.resolve(maximumMultiplier)));
	}

	/**
	 * Computes the limit of the next window.
	 *
	 * @param  currentMaxInFlight Current limit.
	 * @param  throttledRatio     Share of throttled periods of the window (null
	 *                                when unknown).
	 * @param  minimum            Minimum.
	 * @param  maximum            Maximum.
	 * @return                    The next limit.
	 */
	private int computeNextMaxInFlight(
			final int currentMaxInFlight,
			final Double throttledRatio,
			final int minimum,
			final int maximum) {
		final JmsListenerBulkheadDynamicProperties settings = this.groupProperties.getDynamic();
		int nextMaxInFlight = currentMaxInFlight;
		if (throttledRatio != null) {
			if (throttledRatio >= settings.getThrottledRatio()) {
				nextMaxInFlight = (this.hasReachedLimitInWindow ? Math.min(currentMaxInFlight - 1, (int) Math.floor(currentMaxInFlight * settings.getDecreaseFactor()))
						: currentMaxInFlight);
			}
			else if (this.hasWaitingConsumersInWindow) {
				nextMaxInFlight = currentMaxInFlight + (int) Math.ceil(Math.sqrt(currentMaxInFlight));
			}
		}
		return Math.max(minimum, Math.min(maximum, nextMaxInFlight));
	}

	/**
	 * Ends the running window (or starts the first one): applies the next limit
	 * and starts a new window.
	 *
	 * @param currentMaxInFlight Current limit.
	 * @param minimum            Minimum.
	 * @param maximum            Maximum.
	 * @param nowNanos           Now.
	 */
	private void endWindow(
			final int currentMaxInFlight,
			final int minimum,
			final int maximum,
			final long nowNanos) {
		final CpuThrottlingReader.Counters counters = this.throttlingReader.read();
		final Double throttledRatio = ((counters == null) || (this.windowStartCounters == null) ? null
				: counters.getThrottledRatioSince(this.windowStartCounters));
		final int nextMaxInFlight = this.computeNextMaxInFlight(currentMaxInFlight, throttledRatio, minimum, maximum);
		if (nextMaxInFlight != currentMaxInFlight) {
			JmsListenerBulkheadDynamicLimit.LOGGER.debug(
					"JMS listener bulkhead group '{}' limit changed from {} to {} (throttled ratio {}, reached limit {}, consumers waited {}, minimum {}, maximum {}).",
					this.group, currentMaxInFlight, nextMaxInFlight, throttledRatio, this.hasReachedLimitInWindow, this.hasWaitingConsumersInWindow, minimum, maximum);
		}
		this.lastThrottledRatio = throttledRatio;
		this.dynamicMaxInFlight = nextMaxInFlight;
		this.windowStartCounters = counters;
		this.windowEndNanos = nowNanos + this.groupProperties.getDynamic().getWindow().toNanos();
		this.isWindowStarted = true;
		this.hasReachedLimitInWindow = false;
		this.hasWaitingConsumersInWindow = false;
	}

	/**
	 * Records the group's state and, at the end of a window, recomputes the
	 * limit. Called by one thread at a time (the registry's updater).
	 *
	 * @param inFlight Permits in use.
	 * @param waiting  Consumers waiting.
	 */
	public void update(
			final int inFlight,
			final int waiting) {
		if (this.isDynamic()) {
			final int staticMaxInFlight = this.groupProperties.getActualMaxInFlight();
			final int minimum = this.getMinimum(staticMaxInFlight);
			final int maximum = this.getMaximum(staticMaxInFlight, minimum);
			final int actualDynamicMaxInFlight = this.dynamicMaxInFlight;
			final int currentMaxInFlight = Math.max(minimum, Math.min(maximum, (actualDynamicMaxInFlight > 0 ? actualDynamicMaxInFlight : staticMaxInFlight)));
			this.hasReachedLimitInWindow = this.hasReachedLimitInWindow || (waiting > 0) || (inFlight >= currentMaxInFlight);
			this.hasWaitingConsumersInWindow = this.hasWaitingConsumersInWindow || (waiting > 0);
			final long nowNanos = this.nanoClock.getAsLong();
			if (!this.isWindowStarted || ((nowNanos - this.windowEndNanos) >= 0)) {
				this.endWindow(currentMaxInFlight, minimum, maximum, nowNanos);
			}
		}
		else {
			// Restarts from the static limit, with a first window without data.
			this.dynamicMaxInFlight = 0;
			this.lastThrottledRatio = null;
			this.windowStartCounters = null;
			this.isWindowStarted = false;
		}
	}

	/**
	 * Gets the limit: the dynamic one while it applies, else the static one, or
	 * {@link Integer#MAX_VALUE} when the group is not limited.
	 *
	 * @return The limit.
	 */
	@Override
	public int getAsInt() {
		final Integer staticMaxInFlight = this.groupProperties.getActualMaxInFlight();
		final int actualDynamicMaxInFlight = this.dynamicMaxInFlight;
		return (staticMaxInFlight == null ? Integer.MAX_VALUE
				: ((actualDynamicMaxInFlight > 0) && this.isDynamic() ? actualDynamicMaxInFlight : staticMaxInFlight));
	}

	/**
	 * Gets the share of the CPU quota periods of the last window in which the
	 * process was throttled.
	 *
	 * @return The share (0 to 1), or {@link Double#NaN} when unknown.
	 */
	public double getLastThrottledRatio() {
		final Double actualLastThrottledRatio = this.lastThrottledRatio;
		return (actualLastThrottledRatio == null ? Double.NaN : actualLastThrottledRatio);
	}

}
