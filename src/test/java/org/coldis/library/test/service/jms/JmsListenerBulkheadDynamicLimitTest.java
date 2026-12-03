package org.coldis.library.test.service.jms;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.coldis.library.service.cpu.CpuThrottlingReader;
import org.coldis.library.service.jms.JmsListenerBulkhead;
import org.coldis.library.service.jms.JmsListenerBulkheadDynamicLimit;
import org.coldis.library.service.jms.JmsListenerBulkheadGroupProperties;
import org.coldis.library.service.jms.JmsListenerBulkheadPermit;
import org.coldis.library.service.jms.JmsListenerBulkheadReservationProperties;
import org.coldis.library.thread.CpuLimits;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link JmsListenerBulkheadDynamicLimit} and {@link CpuThrottlingReader}: the
 * limit follows the throttling of a cgroup written to a temporary folder, with
 * a manual clock, through a real {@link JmsListenerBulkhead}.
 */
@DisplayName("JMS listener bulkhead dynamic limit")
public class JmsListenerBulkheadDynamicLimitTest {

	/**
	 * Window of the tests.
	 */
	private static final Duration WINDOW = Duration.ofSeconds(5);

	/**
	 * Static handlers per CPU of the tests.
	 */
	private static final double STATIC_MULTIPLIER = 4D;

	/**
	 * Cgroup root.
	 */
	@TempDir
	private Path cgroupRoot;

	/**
	 * Clock, in nanoseconds.
	 */
	private final AtomicLong clockNanos = new AtomicLong(1_000L);

	/**
	 * Cumulative periods written to the cgroup.
	 */
	private long periods;

	/**
	 * Cumulative throttled periods written to the cgroup.
	 */
	private long throttledPeriods;

	/**
	 * Group settings.
	 */
	private JmsListenerBulkheadGroupProperties groupProperties;

	/**
	 * Static limit of the tests.
	 */
	private int staticLimit;

	/**
	 * Minimum of the tests.
	 */
	private int minimumLimit;

	/**
	 * Writes cgroup v2 statistics.
	 *
	 * @param  directory   Directory.
	 * @param  periodsName Name of the periods counter.
	 * @throws IOException If the file cannot be written.
	 */
	private void writeStatistics(
			final Path directory,
			final String periodsName) throws IOException {
		Files.createDirectories(directory);
		Files.writeString(directory.resolve("cpu.stat"), "usage_usec 1000\n" + periodsName + " " + this.periods + "\nnr_throttled " + this.throttledPeriods
				+ "\nthrottled_usec 10\n", StandardCharsets.UTF_8);
	}

	/**
	 * Adds periods to the cgroup and passes a window.
	 *
	 * @param  addedPeriods          Periods added.
	 * @param  addedThrottledPeriods Throttled periods added.
	 * @throws IOException           If the file cannot be written.
	 */
	private void passWindow(
			final long addedPeriods,
			final long addedThrottledPeriods) throws IOException {
		this.periods += addedPeriods;
		this.throttledPeriods += addedThrottledPeriods;
		this.writeStatistics(this.cgroupRoot, "nr_periods");
		this.clockNanos.addAndGet(JmsListenerBulkheadDynamicLimitTest.WINDOW.toNanos());
	}

	/**
	 * Creates a dynamic limit on the test cgroup and clock.
	 *
	 * @return The dynamic limit.
	 */
	private JmsListenerBulkheadDynamicLimit createDynamicLimit() {
		return new JmsListenerBulkheadDynamicLimit("test", this.groupProperties, new CpuThrottlingReader(this.cgroupRoot), CpuLimits.getDefault(),
				this.clockNanos::get);
	}

	/**
	 * Sets up the group and the cgroup.
	 *
	 * @throws IOException If the cgroup cannot be written.
	 */
	@BeforeEach
	public void setUp() throws IOException {
		this.groupProperties = new JmsListenerBulkheadGroupProperties();
		this.groupProperties.setMaxInFlightCpuMultiplier(JmsListenerBulkheadDynamicLimitTest.STATIC_MULTIPLIER);
		this.groupProperties.getDynamic().setWindow(JmsListenerBulkheadDynamicLimitTest.WINDOW);
		this.staticLimit = CpuLimits.getDefault().resolve(JmsListenerBulkheadDynamicLimitTest.STATIC_MULTIPLIER);
		this.minimumLimit = CpuLimits.getDefault().resolve(1D);
		this.periods = 1_000L;
		this.throttledPeriods = 0L;
		this.writeStatistics(this.cgroupRoot, "nr_periods");
	}

	/**
	 * The reader parses cgroup v2 and v1 statistics and computes the throttled
	 * share of a window.
	 *
	 * @throws IOException If the cgroup cannot be written.
	 */
	@Test
	@DisplayName("reads cgroup v2 and v1 throttling counters")
	public void testReadsCounters() throws IOException {
		final CpuThrottlingReader.Counters first = new CpuThrottlingReader(this.cgroupRoot).read();
		Assertions.assertEquals(new CpuThrottlingReader.Counters(1_000L, 0L), first);
		this.periods = 1_100L;
		this.throttledPeriods = 25L;
		this.writeStatistics(this.cgroupRoot, "nr_periods");
		Assertions.assertEquals(0.25D, new CpuThrottlingReader(this.cgroupRoot).read().getThrottledRatioSince(first), 0.0001D);
		Assertions.assertNull(first.getThrottledRatioSince(first));

		final Path cgroupV1Root = this.cgroupRoot.resolve("v1");
		this.writeStatistics(cgroupV1Root.resolve("cpu,cpuacct"), "nr_periods");
		Assertions.assertEquals(new CpuThrottlingReader.Counters(1_100L, 25L), new CpuThrottlingReader(cgroupV1Root).read());
		Assertions.assertNull(new CpuThrottlingReader(this.cgroupRoot.resolve("missing")).read());
		this.writeStatistics(this.cgroupRoot.resolve("partial"), "other");
		Assertions.assertNull(new CpuThrottlingReader(this.cgroupRoot.resolve("partial")).read());
		final Path cgroupV1CpuRoot = this.cgroupRoot.resolve("v1-cpu");
		this.writeStatistics(cgroupV1CpuRoot.resolve("cpu"), "nr_periods");
		Assertions.assertEquals(new CpuThrottlingReader.Counters(1_100L, 25L), new CpuThrottlingReader(cgroupV1CpuRoot).read());

		// Counters that went back (a cgroup reset) give no share; the share is
		// capped at 1.
		Assertions.assertNull(new CpuThrottlingReader.Counters(10L, 0L).getThrottledRatioSince(first));
		Assertions.assertNull(new CpuThrottlingReader.Counters(1_100L, 0L).getThrottledRatioSince(new CpuThrottlingReader.Counters(1_000L, 5L)));
		Assertions.assertEquals(1D, new CpuThrottlingReader.Counters(1_010L, 50L).getThrottledRatioSince(first), 0.0001D);
	}

	/**
	 * Throttled windows lower the limit down to the minimum while JMS uses it;
	 * healthy windows with waiting consumers raise it back up to the static
	 * limit, through a real bulkhead.
	 *
	 * @throws IOException If the cgroup cannot be written.
	 */
	@Test
	@DisplayName("lowers the limit while throttled and busy, raises it back with demand")
	public void testFollowsThrottling() throws IOException {
		final JmsListenerBulkheadDynamicLimit dynamicLimit = this.createDynamicLimit();
		final JmsListenerBulkhead bulkhead = new JmsListenerBulkhead("test", dynamicLimit, Map.of());
		dynamicLimit.update(0, 0);
		Assertions.assertEquals(this.staticLimit, bulkhead.getMaxInFlight());
		Assertions.assertTrue(Double.isNaN(dynamicLimit.getLastThrottledRatio()));

		int expectedLimit = this.staticLimit;
		for (int window = 0; window < 20; window++) {
			this.passWindow(50L, 25L);
			dynamicLimit.update(expectedLimit, 3);
			expectedLimit = Math.max(this.minimumLimit, Math.min(expectedLimit - 1, (int) Math.floor(expectedLimit * 0.75D)));
			Assertions.assertEquals(expectedLimit, bulkhead.getMaxInFlight());
			Assertions.assertEquals(0.5D, dynamicLimit.getLastThrottledRatio(), 0.0001D);
		}
		Assertions.assertEquals(this.minimumLimit, bulkhead.getMaxInFlight());

		for (int window = 0; window < 20; window++) {
			this.passWindow(50L, 0L);
			dynamicLimit.update(expectedLimit, 2);
			expectedLimit = Math.min(this.staticLimit, expectedLimit + (int) Math.ceil(Math.sqrt(expectedLimit)));
			Assertions.assertEquals(expectedLimit, bulkhead.getMaxInFlight());
		}
		Assertions.assertEquals(this.staticLimit, bulkhead.getMaxInFlight());
	}

	/**
	 * A busy window counts even when the last call of the window is idle, and
	 * the limit changes only at the end of a window.
	 *
	 * @throws IOException If the cgroup cannot be written.
	 */
	@Test
	@DisplayName("changes the limit once per window, from the whole window")
	public void testOncePerWindow() throws IOException {
		final JmsListenerBulkheadDynamicLimit dynamicLimit = this.createDynamicLimit();
		dynamicLimit.update(0, 0);
		dynamicLimit.update(this.staticLimit, 0);
		Assertions.assertEquals(this.staticLimit, dynamicLimit.getAsInt());
		this.passWindow(50L, 50L);
		dynamicLimit.update(0, 0);
		Assertions.assertTrue(dynamicLimit.getAsInt() < this.staticLimit);
	}

	/**
	 * Throttling while JMS does not use its limit, or a healthy window without
	 * waiting consumers, keeps the limit; so does a cgroup without statistics.
	 *
	 * @throws IOException If the cgroup cannot be written.
	 */
	@Test
	@DisplayName("keeps the limit when JMS is not the cause or there is no data")
	public void testKeepsLimit() throws IOException {
		final JmsListenerBulkheadDynamicLimit dynamicLimit = this.createDynamicLimit();
		dynamicLimit.update(0, 0);
		this.passWindow(50L, 50L);
		dynamicLimit.update(0, 0);
		Assertions.assertEquals(this.staticLimit, dynamicLimit.getAsInt());
		Assertions.assertEquals(1D, dynamicLimit.getLastThrottledRatio(), 0.0001D);

		this.passWindow(50L, 50L);
		dynamicLimit.update(this.staticLimit, 1);
		final int loweredLimit = dynamicLimit.getAsInt();
		Assertions.assertTrue(loweredLimit < this.staticLimit);
		this.passWindow(50L, 0L);
		dynamicLimit.update(loweredLimit, 0);
		Assertions.assertEquals(loweredLimit, dynamicLimit.getAsInt());

		final JmsListenerBulkheadDynamicLimit withoutCgroup = new JmsListenerBulkheadDynamicLimit("test", this.groupProperties,
				new CpuThrottlingReader(this.cgroupRoot.resolve("missing")), CpuLimits.getDefault(), this.clockNanos::get);
		for (int window = 0; window < 3; window++) {
			this.passWindow(50L, 50L);
			withoutCgroup.update(this.staticLimit, 5);
		}
		Assertions.assertEquals(this.staticLimit, withoutCgroup.getAsInt());
		Assertions.assertTrue(Double.isNaN(withoutCgroup.getLastThrottledRatio()));
	}

	/**
	 * An explicit max-in-flight, or the dynamic limit disabled, supplies the
	 * static limit at once; the dynamic limit restarts from the static limit
	 * when it applies again. A multiplier of 0 leaves the group not limited.
	 *
	 * @throws IOException If the cgroup cannot be written.
	 */
	@Test
	@DisplayName("is fixed by an explicit max-in-flight or when disabled")
	public void testStaticWhenNotDynamic() throws IOException {
		final JmsListenerBulkheadDynamicLimit dynamicLimit = this.createDynamicLimit();
		dynamicLimit.update(0, 0);
		this.passWindow(50L, 50L);
		dynamicLimit.update(this.staticLimit, 1);
		Assertions.assertTrue(dynamicLimit.getAsInt() < this.staticLimit);

		this.groupProperties.setMaxInFlight(this.staticLimit + 7);
		Assertions.assertFalse(dynamicLimit.isDynamic());
		Assertions.assertEquals(this.staticLimit + 7, dynamicLimit.getAsInt());
		dynamicLimit.update(0, 0);
		this.groupProperties.setMaxInFlight(null);
		Assertions.assertEquals(this.staticLimit, dynamicLimit.getAsInt());

		this.groupProperties.getDynamic().setEnabled(false);
		this.passWindow(50L, 50L);
		dynamicLimit.update(this.staticLimit, 1);
		Assertions.assertEquals(this.staticLimit, dynamicLimit.getAsInt());

		this.groupProperties.setMaxInFlightCpuMultiplier(0D);
		Assertions.assertEquals(Integer.MAX_VALUE, dynamicLimit.getAsInt());
	}

	/**
	 * The minimum never goes below the reserved permits plus one, and an explicit
	 * dynamic maximum caps the raises.
	 *
	 * @throws IOException If the cgroup cannot be written.
	 */
	@Test
	@DisplayName("respects reservations and the dynamic maximum")
	public void testBounds() throws IOException {
		final JmsListenerBulkheadReservationProperties reservation = new JmsListenerBulkheadReservationProperties();
		reservation.setPermits(this.staticLimit - 1);
		reservation.setDestinations(List.of("reserved"));
		this.groupProperties.getReserved().put("reserved", reservation);
		final JmsListenerBulkheadDynamicLimit dynamicLimit = this.createDynamicLimit();
		dynamicLimit.update(0, 0);
		for (int window = 0; window < 5; window++) {
			this.passWindow(50L, 50L);
			dynamicLimit.update(this.staticLimit, 3);
		}
		Assertions.assertEquals(this.staticLimit, dynamicLimit.getAsInt());

		this.groupProperties.getReserved().clear();
		this.groupProperties.getDynamic().setMaxInFlightCpuMultiplier(6D);
		final int maximumLimit = CpuLimits.getDefault().resolve(6D);
		for (int window = 0; window < 30; window++) {
			this.passWindow(50L, 0L);
			dynamicLimit.update(dynamicLimit.getAsInt(), 3);
		}
		Assertions.assertEquals(maximumLimit, dynamicLimit.getAsInt());
	}

	/**
	 * Permits held when the limit is lowered stay valid: new ones wait until the
	 * handlers in flight go under the new limit.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("a lowered limit applies as handlers finish")
	public void testLoweredLimitAppliesAsHandlersFinish() throws Exception {
		final JmsListenerBulkheadDynamicLimit dynamicLimit = this.createDynamicLimit();
		final JmsListenerBulkhead bulkhead = new JmsListenerBulkhead("test", dynamicLimit, Map.of());
		dynamicLimit.update(0, 0);
		final List<JmsListenerBulkheadPermit> permits = new ArrayList<>();
		for (int permit = 0; permit < this.staticLimit; permit++) {
			permits.add(bulkhead.acquire(null, "queue", Duration.ofMillis(10), () -> false));
		}
		this.passWindow(50L, 50L);
		dynamicLimit.update(bulkhead.getInFlight(), bulkhead.getWaiting());
		final int loweredLimit = bulkhead.getMaxInFlight();
		Assertions.assertTrue(loweredLimit < this.staticLimit);
		// The gate stays closed until the handlers in flight go under the lowered
		// limit (not the static one), then opens.
		for (final JmsListenerBulkheadPermit permit : permits) {
			Assertions.assertEquals(bulkhead.getInFlight() < loweredLimit, bulkhead.isGateOpen(null), "in flight " + bulkhead.getInFlight());
			permit.close();
			Assertions.assertEquals(bulkhead.getInFlight() < loweredLimit, bulkhead.isGateOpen(null), "in flight " + bulkhead.getInFlight());
		}
		Assertions.assertEquals(0, bulkhead.getInFlight());
	}

	/**
	 * A static limit below the dynamic minimum is never raised while no dynamic
	 * maximum is set; with one, the minimum applies.
	 *
	 * @throws IOException If the cgroup cannot be written.
	 */
	@Test
	@DisplayName("never raises a static limit below the dynamic minimum")
	public void testStaticLimitBelowMinimum() throws IOException {
		this.groupProperties.setMaxInFlightCpuMultiplier(0.5D);
		this.groupProperties.getDynamic().setMinInFlightCpuMultiplier(2D);
		final int lowStaticLimit = CpuLimits.getDefault().resolve(0.5D);
		final JmsListenerBulkheadDynamicLimit dynamicLimit = this.createDynamicLimit();
		dynamicLimit.update(0, 0);
		for (int window = 0; window < 3; window++) {
			this.passWindow(50L, 0L);
			dynamicLimit.update(lowStaticLimit, 3);
			Assertions.assertEquals(lowStaticLimit, dynamicLimit.getAsInt());
		}
		this.groupProperties.getDynamic().setMaxInFlightCpuMultiplier(3D);
		this.passWindow(50L, 50L);
		dynamicLimit.update(lowStaticLimit, 3);
		Assertions.assertEquals(CpuLimits.getDefault().resolve(2D), dynamicLimit.getAsInt());
	}

	/**
	 * Literal limits with a pinned CPU count (2 CPUs, dynamic minimum 1 and
	 * maximum 4 per CPU): down to the minimum, then up 2, 4, 6, 8 (capped), then
	 * down 8, 6, 4, 3, 2.
	 *
	 * @throws IOException If the cgroup cannot be written.
	 */
	@Test
	@DisplayName("follows literal steps with a pinned CPU count")
	public void testLiteralSteps() throws IOException {
		final Path noQuotaRoot = this.cgroupRoot.resolve("no-quota");
		Files.createDirectories(noQuotaRoot);
		final CpuLimits twoCpus = new CpuLimits(noQuotaRoot, () -> 2);
		this.groupProperties.getDynamic().setMaxInFlightCpuMultiplier(4D);
		final JmsListenerBulkheadDynamicLimit dynamicLimit = new JmsListenerBulkheadDynamicLimit("test", this.groupProperties,
				new CpuThrottlingReader(this.cgroupRoot), twoCpus, this.clockNanos::get);
		dynamicLimit.update(0, 0);
		for (int window = 0; window < 10; window++) {
			this.passWindow(50L, 50L);
			dynamicLimit.update(Integer.MAX_VALUE, 1);
		}
		Assertions.assertEquals(2, dynamicLimit.getAsInt());
		for (final int expectedLimit : new int[] { 4, 6, 8, 8 }) {
			this.passWindow(50L, 0L);
			dynamicLimit.update(dynamicLimit.getAsInt(), 1);
			Assertions.assertEquals(expectedLimit, dynamicLimit.getAsInt());
		}
		for (final int expectedLimit : new int[] { 6, 4, 3, 2, 2 }) {
			this.passWindow(50L, 50L);
			dynamicLimit.update(dynamicLimit.getAsInt(), 1);
			Assertions.assertEquals(expectedLimit, dynamicLimit.getAsInt());
		}
	}

}
