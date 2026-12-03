package org.coldis.library.service.cpu;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

import org.apache.commons.lang3.StringUtils;
import org.coldis.library.thread.CpuLimits;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the CPU throttling counters of the process's cgroup: the CFS periods
 * that elapsed while the cgroup had runnable tasks ({@code nr_periods}) and
 * those in which it used its whole quota and was throttled
 * ({@code nr_throttled}), from {@code cpu.stat}: cgroup v2 at the root, else v1
 * under {@code cpu} or {@code cpu,cpuacct}. The counters are cumulative: the
 * share of throttled periods of a window is the ratio of their increases
 * ({@link Counters#getThrottledRatioSince(Counters)}). Plain Java, no Spring;
 * reads a file on every call, so callers keep it off hot paths.
 */
public class CpuThrottlingReader {

	/**
	 * Logger.
	 */
	private static final Logger LOGGER = LoggerFactory.getLogger(CpuThrottlingReader.class);

	/**
	 * Name of the statistics file.
	 */
	private static final String STATISTICS_FILE = "cpu.stat";

	/**
	 * Periods counter.
	 */
	private static final String PERIODS_COUNTER = "nr_periods";

	/**
	 * Throttled periods counter.
	 */
	private static final String THROTTLED_PERIODS_COUNTER = "nr_throttled";

	/**
	 * Cumulative throttling counters.
	 *
	 * @param periods          CFS periods with runnable tasks.
	 * @param throttledPeriods Of those, periods in which the cgroup was throttled.
	 */
	public record Counters(long periods, long throttledPeriods) {

		/**
		 * Gets the share of throttled periods since earlier counters.
		 *
		 * @param  previous Earlier counters.
		 * @return          The share (0 to 1), or null when no period elapsed (no
		 *                  quota, an idle cgroup, or counters that went back).
		 */
		public Double getThrottledRatioSince(
				final Counters previous) {
			final long elapsedPeriods = this.periods - previous.periods();
			final long elapsedThrottledPeriods = this.throttledPeriods - previous.throttledPeriods();
			return ((elapsedPeriods > 0) && (elapsedThrottledPeriods >= 0) ? Math.min(1D, elapsedThrottledPeriods / (double) elapsedPeriods) : null);
		}

	}

	/**
	 * Process-wide instance (the {@link CpuLimits#CGROUP_ROOT} root).
	 */
	private static final CpuThrottlingReader DEFAULT = new CpuThrottlingReader(CpuLimits.CGROUP_ROOT);

	/**
	 * Cgroup root.
	 */
	private final Path cgroupRoot;

	/**
	 * Constructor.
	 *
	 * @param cgroupRoot Cgroup root.
	 */
	public CpuThrottlingReader(final Path cgroupRoot) {
		this.cgroupRoot = Objects.requireNonNull(cgroupRoot);
	}

	/**
	 * Gets the process-wide instance.
	 *
	 * @return The process-wide instance.
	 */
	public static CpuThrottlingReader getDefault() {
		return CpuThrottlingReader.DEFAULT;
	}

	/**
	 * Parses the counters of a statistics file.
	 *
	 * @param  statistics Statistics file content.
	 * @return            The counters, or null when the file lacks them.
	 */
	private static Counters parseCounters(
			final String statistics) {
		Long periods = null;
		Long throttledPeriods = null;
		for (final String line : statistics.split("\\R")) {
			final String counter = StringUtils.substringBefore(line.trim(), " ");
			final String value = StringUtils.substringAfter(line.trim(), " ").trim();
			if (value.matches("\\d+")) {
				periods = (CpuThrottlingReader.PERIODS_COUNTER.equals(counter) ? Long.valueOf(value) : periods);
				throttledPeriods = (CpuThrottlingReader.THROTTLED_PERIODS_COUNTER.equals(counter) ? Long.valueOf(value) : throttledPeriods);
			}
		}
		return ((periods == null) || (throttledPeriods == null) ? null : new Counters(periods, throttledPeriods));
	}

	/**
	 * Reads the counters of one statistics file.
	 *
	 * @param  file Statistics file.
	 * @return      The counters, or null when the file cannot be read or lacks
	 *              them.
	 */
	private static Counters readCounters(
			final Path file) {
		Counters counters = null;
		try {
			counters = (Files.isReadable(file) ? CpuThrottlingReader.parseCounters(Files.readString(file, StandardCharsets.UTF_8)) : null);
		}
		catch (final IOException exception) {
			CpuThrottlingReader.LOGGER.debug("Could not read '{}'.", file, exception);
		}
		return counters;
	}

	/**
	 * Reads the current counters: cgroup v2, else v1.
	 *
	 * @return The counters, or null when no cgroup statistics are available.
	 */
	public Counters read() {
		Counters counters = null;
		for (final String controller : List.of("", "cpu", "cpu,cpuacct")) {
			final Path directory = (controller.isEmpty() ? this.cgroupRoot : this.cgroupRoot.resolve(controller));
			counters = (counters == null ? CpuThrottlingReader.readCounters(directory.resolve(CpuThrottlingReader.STATISTICS_FILE)) : counters);
		}
		return counters;
	}

}
