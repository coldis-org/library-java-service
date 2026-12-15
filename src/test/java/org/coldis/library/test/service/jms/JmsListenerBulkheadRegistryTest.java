package org.coldis.library.test.service.jms;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.coldis.library.service.jms.JmsListenerBulkhead;
import org.coldis.library.service.jms.JmsListenerBulkheadBinding;
import org.coldis.library.service.jms.JmsListenerBulkheadGroupProperties;
import org.coldis.library.service.jms.JmsListenerBulkheadPermit;
import org.coldis.library.service.jms.JmsListenerBulkheadProperties;
import org.coldis.library.service.jms.JmsListenerBulkheadRegistry;
import org.coldis.library.test.TestHelper;
import org.coldis.library.thread.CpuLimits;
import org.coldis.library.thread.CpuThrottlingReader;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jms.listener.DefaultMessageListenerContainer;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * {@link JmsListenerBulkheadRegistry}: properties, validation, group and
 * reservation resolution and gauges, in a small context of its own (no broker:
 * the containers are never started).
 */
@DisplayName("JMS listener bulkhead registry")
public class JmsListenerBulkheadRegistryTest {

	/**
	 * Property prefix.
	 */
	private static final String PREFIX = JmsListenerBulkheadProperties.PREFIX + ".";

	/**
	 * Context with the bulkhead properties, the registry and a meter registry.
	 */
	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(JmsListenerBulkheadProperties.class)
	@Import(JmsListenerBulkheadRegistry.class)
	static class BulkheadContext {

		/**
		 * Meter registry.
		 *
		 * @return The meter registry.
		 */
		@Bean
		public MeterRegistry meterRegistry() {
			return new SimpleMeterRegistry();
		}

	}

	/**
	 * Context runner.
	 */
	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner().withUserConfiguration(BulkheadContext.class);

	/**
	 * Creates a listener container (never started).
	 *
	 * @param  destination Destination.
	 * @return             The container.
	 */
	private static DefaultMessageListenerContainer container(
			final String destination) {
		final DefaultMessageListenerContainer listenerContainer = new DefaultMessageListenerContainer();
		listenerContainer.setDestinationName(destination);
		return listenerContainer;
	}

	/**
	 * Gets a gauge value.
	 *
	 * @param  meterRegistry Meter registry.
	 * @param  name          Name.
	 * @param  group         Group tag.
	 * @return               The value.
	 */
	private static double gauge(
			final MeterRegistry meterRegistry,
			final String name,
			final String group) {
		final Gauge gauge = meterRegistry.find(name).tag("group", group).gauge();
		Assertions.assertNotNull(gauge, name + " of group " + group);
		return gauge.value();
	}

	/**
	 * Tests that the bulkhead is on by default, limiting the default group to the
	 * default handlers per CPU.
	 */
	@Test
	@DisplayName("Without properties the bulkhead is enabled with the default handlers per CPU")
	public void testEnabledByDefault() {
		this.contextRunner.run(context -> {
			final JmsListenerBulkheadRegistry registry = context.getBean(JmsListenerBulkheadRegistry.class);
			Assertions.assertTrue(registry.isEnabled());
			Assertions.assertEquals((int) Math.ceil(CpuLimits.getDefault().getCpus() * JmsListenerBulkheadGroupProperties.DEFAULT_MAX_IN_FLIGHT_CPU_MULTIPLIER),
					registry.getBulkhead(JmsListenerBulkheadProperties.DEFAULT_GROUP).getMaxInFlight());
		});
	}

	/**
	 * Tests that enabled=false limits nothing.
	 */
	@Test
	@DisplayName("enabled=false disables the bulkhead and nothing is bound")
	public void testDisabled() {
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=false").run(context -> {
			final JmsListenerBulkheadRegistry registry = context.getBean(JmsListenerBulkheadRegistry.class);
			Assertions.assertFalse(registry.isEnabled());
			Assertions.assertNull(registry.bind(JmsListenerBulkheadRegistryTest.container("queue"), "factory", null));
			Assertions.assertNull(registry.bind(new DefaultMessageListenerContainer(), null, null));
			Assertions.assertNull(registry.getBulkhead(JmsListenerBulkheadProperties.DEFAULT_GROUP));
		});
	}

	/**
	 * Tests that a disabled bulkhead ignores a limit.
	 */
	@Test
	@DisplayName("A limit with enabled=false limits nothing")
	public void testLimitWithoutEnabled() {
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=false",
				JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight=4").run(context -> {
			Assertions.assertNull(context.getBean(JmsListenerBulkheadRegistry.class).bind(JmsListenerBulkheadRegistryTest.container("queue"), null, null));
		});
	}

	/**
	 * Tests that an enabled bulkhead without a limit limits nothing.
	 */
	@Test
	@DisplayName("enabled=true alone limits the default group to the default handlers per CPU; a multiplier of 0 leaves it unlimited")
	public void testEnabledWithoutLimit() {
		Assertions.assertEquals(4D, JmsListenerBulkheadGroupProperties.DEFAULT_MAX_IN_FLIGHT_CPU_MULTIPLIER);
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=true").run(context -> {
			final JmsListenerBulkheadRegistry registry = context.getBean(JmsListenerBulkheadRegistry.class);
			Assertions.assertTrue(registry.isEnabled());
			Assertions.assertEquals((int) Math.ceil(CpuLimits.getDefault().getCpus() * JmsListenerBulkheadGroupProperties.DEFAULT_MAX_IN_FLIGHT_CPU_MULTIPLIER),
					registry.getBulkhead(JmsListenerBulkheadProperties.DEFAULT_GROUP).getMaxInFlight());
		});
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=true",
				JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight-cpu-multiplier=0").run(context -> {
					final JmsListenerBulkheadRegistry registry = context.getBean(JmsListenerBulkheadRegistry.class);
					Assertions.assertNull(registry.bind(JmsListenerBulkheadRegistryTest.container("queue"), null, null));
					Assertions.assertNull(registry.getBulkhead(JmsListenerBulkheadProperties.DEFAULT_GROUP));
				});
	}

	/**
	 * Tests the default group limit and its gauges.
	 */
	@Test
	@DisplayName("max-in-flight limits the default group and registers its gauges")
	public void testDefaultGroup() {
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=true", JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight=4")
				.run(context -> {
					final JmsListenerBulkheadRegistry registry = context.getBean(JmsListenerBulkheadRegistry.class);
					final MeterRegistry meterRegistry = context.getBean(MeterRegistry.class);
					final JmsListenerBulkheadBinding binding = registry.bind(JmsListenerBulkheadRegistryTest.container("queue"), "factory", null);
					Assertions.assertNotNull(binding);
					Assertions.assertEquals(JmsListenerBulkheadProperties.DEFAULT_GROUP, binding.getBulkhead().getGroup());
					Assertions.assertEquals("queue", binding.getDestination());
					Assertions.assertNull(binding.getReservation());
					Assertions.assertEquals(4, binding.getBulkhead().getMaxInFlight());
					Assertions.assertSame(binding.getBulkhead(), registry.bind(new DefaultMessageListenerContainer(), null, null).getBulkhead());
					Assertions.assertEquals("unknown", registry.bind(new DefaultMessageListenerContainer(), null, null).getDestination());
					Assertions.assertEquals(4D, JmsListenerBulkheadRegistryTest.gauge(meterRegistry, JmsListenerBulkheadRegistry.MAX_IN_FLIGHT_METRIC,
							JmsListenerBulkheadProperties.DEFAULT_GROUP));
					Assertions.assertEquals(0D, JmsListenerBulkheadRegistryTest.gauge(meterRegistry, JmsListenerBulkheadRegistry.IN_FLIGHT_METRIC,
							JmsListenerBulkheadProperties.DEFAULT_GROUP));
					Assertions.assertEquals(0D, JmsListenerBulkheadRegistryTest.gauge(meterRegistry, JmsListenerBulkheadRegistry.WAITING_METRIC,
							JmsListenerBulkheadProperties.DEFAULT_GROUP));
					Assertions.assertNotNull(meterRegistry.find(JmsListenerBulkheadRegistry.WAIT_METRIC).tag("group", JmsListenerBulkheadProperties.DEFAULT_GROUP)
							.tag("destination", "queue").timer());
				});
	}

	/**
	 * Tests that the CPU multiplier wins over the fixed limit.
	 */
	@Test
	@DisplayName("max-in-flight wins over max-in-flight-cpu-multiplier; the multiplier alone is per CPU of the CPU source, raised to the reserved permits plus one")
	public void testCpuMultiplier() {
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=true", JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight=1000",
				JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight-cpu-multiplier=0.5").run(context -> {
					Assertions.assertEquals(1000,
							context.getBean(JmsListenerBulkheadRegistry.class).getBulkhead(JmsListenerBulkheadProperties.DEFAULT_GROUP).getMaxInFlight());
				});
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=true",
				JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight-cpu-multiplier=0.5").run(context -> {
					Assertions.assertEquals((int) Math.ceil(CpuLimits.getDefault().getCpus() * 0.5),
							context.getBean(JmsListenerBulkheadRegistry.class).getBulkhead(JmsListenerBulkheadProperties.DEFAULT_GROUP).getMaxInFlight());
				});
		// A per-CPU limit (1 here) below the reserved permits starts with the reserved permits plus one.
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=true",
				JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight-cpu-multiplier=0.0001", JmsListenerBulkheadRegistryTest.PREFIX + "reserved.critical.permits=5",
				JmsListenerBulkheadRegistryTest.PREFIX + "reserved.critical.destinations=queue").run(context -> {
					Assertions.assertNull(context.getStartupFailure());
					Assertions.assertEquals(6,
							context.getBean(JmsListenerBulkheadRegistry.class).getBulkhead(JmsListenerBulkheadProperties.DEFAULT_GROUP).getMaxInFlight());
				});
	}

	/**
	 * Tests group resolution.
	 */
	@Test
	@DisplayName("Group: the factory's explicit group, then the group listing the factory, then default")
	public void testGroups() {
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=true", JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight=10",
				JmsListenerBulkheadRegistryTest.PREFIX + "groups.low.factories=lowFactory", JmsListenerBulkheadRegistryTest.PREFIX + "groups.low.max-in-flight=2",
				JmsListenerBulkheadRegistryTest.PREFIX + "groups.high.max-in-flight=5", JmsListenerBulkheadRegistryTest.PREFIX + "groups.unlimited.factories=freeFactory",
				JmsListenerBulkheadRegistryTest.PREFIX + "groups.unlimited.max-in-flight-cpu-multiplier=0")
				.run(context -> {
					final JmsListenerBulkheadRegistry registry = context.getBean(JmsListenerBulkheadRegistry.class);
					Assertions.assertEquals("low", registry.resolveGroup("lowFactory", null));
					Assertions.assertEquals(2, registry.bind(JmsListenerBulkheadRegistryTest.container("queue"), "lowFactory", null).getBulkhead().getMaxInFlight());
					Assertions.assertEquals("high", registry.resolveGroup("lowFactory", "high"));
					Assertions.assertEquals(5, registry.bind(JmsListenerBulkheadRegistryTest.container("queue"), "lowFactory", "high").getBulkhead().getMaxInFlight());
					Assertions.assertEquals(JmsListenerBulkheadProperties.DEFAULT_GROUP,
							registry.resolveGroup("otherFactory", null));
					Assertions.assertEquals(JmsListenerBulkheadProperties.DEFAULT_GROUP, registry.resolveGroup(null, null));
					Assertions.assertEquals(10,
							registry.bind(JmsListenerBulkheadRegistryTest.container("queue"), "otherFactory", null).getBulkhead().getMaxInFlight());
					Assertions.assertNull(registry.bind(JmsListenerBulkheadRegistryTest.container("queue"), "freeFactory", null));
					Assertions.assertNull(registry.bind(JmsListenerBulkheadRegistryTest.container("queue"), "lowFactory", "missing"));
				});
	}

	/**
	 * Tests reservation resolution.
	 */
	@Test
	@DisplayName("Reservation: by destination (also a fully qualified queue), else by factory")
	public void testReservations() {
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=true", JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight=4",
				JmsListenerBulkheadRegistryTest.PREFIX + "reserved.by-destination.permits=1",
				JmsListenerBulkheadRegistryTest.PREFIX + "reserved.by-destination.destinations=queue/a, queue/b",
				JmsListenerBulkheadRegistryTest.PREFIX + "reserved.by-factory.permits=2", JmsListenerBulkheadRegistryTest.PREFIX + "reserved.by-factory.factories=factoryB")
				.run(context -> {
					final JmsListenerBulkheadRegistry registry = context.getBean(JmsListenerBulkheadRegistry.class);
					final MeterRegistry meterRegistry = context.getBean(MeterRegistry.class);
					Assertions.assertEquals("by-destination", registry.bind(JmsListenerBulkheadRegistryTest.container("queue/a"), "factoryB", null).getReservation());
					Assertions.assertEquals("by-destination", registry.bind(JmsListenerBulkheadRegistryTest.container("queue/b"), null, null).getReservation());
					Assertions.assertEquals("by-factory", registry.bind(JmsListenerBulkheadRegistryTest.container("queue/c"), "factoryB", null).getReservation());
					Assertions.assertEquals("by-destination",
							registry.bind(JmsListenerBulkheadRegistryTest.container("address/a::queue/a"), null, null).getReservation());
					Assertions.assertNull(registry.bind(JmsListenerBulkheadRegistryTest.container("queue/c"), null, null).getReservation());
					Assertions.assertEquals(2D, meterRegistry.find(JmsListenerBulkheadRegistry.RESERVED_PERMITS_METRIC)
							.tag("group", JmsListenerBulkheadProperties.DEFAULT_GROUP).tag("reservation", "by-factory").gauge().value());
					Assertions.assertEquals(0D, meterRegistry.find(JmsListenerBulkheadRegistry.RESERVED_IN_FLIGHT_METRIC)
							.tag("group", JmsListenerBulkheadProperties.DEFAULT_GROUP).tag("reservation", "by-destination").gauge().value());
				});
	}

	/**
	 * Asserts that the context fails to start with a message naming a property.
	 *
	 * @param property Property the message must name.
	 * @param values   Property values.
	 */
	private void assertInvalid(
			final String property,
			final String... values) {
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=true").withPropertyValues(values).run(context -> {
			Assertions.assertNotNull(context.getStartupFailure());
			Throwable cause = context.getStartupFailure();
			while (cause.getCause() != null) {
				cause = cause.getCause();
			}
			Assertions.assertInstanceOf(IllegalArgumentException.class, cause);
			Assertions.assertTrue(cause.getMessage().contains(property), cause.getMessage());
		});
	}

	/**
	 * Tests the startup validation.
	 */
	@Test
	@DisplayName("Invalid settings fail the startup with a message naming the property")
	public void testValidation() {
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "reserved.*.permits", JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight=2",
				JmsListenerBulkheadRegistryTest.PREFIX + "reserved.critical.permits=2", JmsListenerBulkheadRegistryTest.PREFIX + "reserved.critical.destinations=queue");
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "reserved.*.permits", JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight-cpu-multiplier=0",
				JmsListenerBulkheadRegistryTest.PREFIX + "reserved.critical.permits=1",
				JmsListenerBulkheadRegistryTest.PREFIX + "reserved.critical.destinations=queue");
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "reserved.second.destinations", JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight=5",
				JmsListenerBulkheadRegistryTest.PREFIX + "reserved.first.permits=1", JmsListenerBulkheadRegistryTest.PREFIX + "reserved.first.destinations=queue",
				JmsListenerBulkheadRegistryTest.PREFIX + "reserved.second.permits=1", JmsListenerBulkheadRegistryTest.PREFIX + "reserved.second.destinations=queue");
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "reserved.critical.permits", JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight=5",
				JmsListenerBulkheadRegistryTest.PREFIX + "reserved.critical.permits=0");
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "groups.second.factories",
				JmsListenerBulkheadRegistryTest.PREFIX + "groups.first.factories=factory", JmsListenerBulkheadRegistryTest.PREFIX + "groups.second.factories=factory");
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "groups.low.max-wait-deliveries",
				JmsListenerBulkheadRegistryTest.PREFIX + "groups.low.max-wait-deliveries=0");
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "groups.default", JmsListenerBulkheadRegistryTest.PREFIX + "groups.default.max-in-flight=1");
	}

	/**
	 * Tests that the default group limit follows the property at runtime.
	 */
	@Test
	@DisplayName("A changed max-in-flight applies live to the default group")
	public void testLiveLimit() {
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "enabled=true", JmsListenerBulkheadRegistryTest.PREFIX + "max-in-flight=4")
				.run(context -> {
					final JmsListenerBulkheadProperties properties = context.getBean(JmsListenerBulkheadProperties.class);
					final JmsListenerBulkhead bulkhead = context.getBean(JmsListenerBulkheadRegistry.class)
							.getBulkhead(JmsListenerBulkheadProperties.DEFAULT_GROUP);
					properties.setMaxInFlight(7);
					Assertions.assertEquals(7, bulkhead.getMaxInFlight());
					Assertions.assertEquals(7D, JmsListenerBulkheadRegistryTest.gauge(context.getBean(MeterRegistry.class),
							JmsListenerBulkheadRegistry.MAX_IN_FLIGHT_METRIC, JmsListenerBulkheadProperties.DEFAULT_GROUP));
				});
	}


	/**
	 * Tests that invalid dynamic limit settings fail the startup, naming the
	 * property, and are ignored when the dynamic limit is disabled.
	 */
	@Test
	@DisplayName("Invalid dynamic limit settings fail the startup")
	public void testInvalidDynamicSettings() {
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.min-in-flight-cpu-multiplier",
				JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.min-in-flight-cpu-multiplier=0");
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.max-in-flight-cpu-multiplier",
				JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.min-in-flight-cpu-multiplier=2",
				JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.max-in-flight-cpu-multiplier=1");
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "groups.low.dynamic.throttled-ratio",
				JmsListenerBulkheadRegistryTest.PREFIX + "groups.low.dynamic.throttled-ratio=0");
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.decrease-factor",
				JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.decrease-factor=1");
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.window", JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.window=0s");
		this.contextRunner.withPropertyValues(JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.enabled=false",
				JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.decrease-factor=1").run(context -> Assertions.assertNull(context.getStartupFailure()));
		// Groups inherit nothing: the top-level switch does not turn off a group's
		// dynamic limit, so its settings are still validated.
		this.assertInvalid(JmsListenerBulkheadRegistryTest.PREFIX + "groups.low.dynamic.decrease-factor",
				JmsListenerBulkheadRegistryTest.PREFIX + "dynamic.enabled=false", JmsListenerBulkheadRegistryTest.PREFIX + "groups.low.dynamic.decrease-factor=1");
	}

	/**
	 * Tests that the registry's updater lowers the default group's limit while
	 * its cgroup is throttled and its handlers use the limit, and publishes the
	 * throttled share.
	 *
	 * @param  cgroupRoot Cgroup root.
	 * @throws Exception  If the test fails.
	 */
	@Test
	@DisplayName("The updater lowers the limit while the cgroup is throttled")
	public void testDynamicLimitUpdater(
			@TempDir
			final Path cgroupRoot) throws Exception {
		final JmsListenerBulkheadProperties properties = new JmsListenerBulkheadProperties();
		properties.getDynamic().setWindow(Duration.ofMillis(50));
		final MeterRegistry meterRegistry = new SimpleMeterRegistry();
		final StaticListableBeanFactory beanFactory = new StaticListableBeanFactory(Map.of("meterRegistry", meterRegistry));
		final JmsListenerBulkheadRegistry registry = new JmsListenerBulkheadRegistry(properties, beanFactory.getBeanProvider(MeterRegistry.class),
				new CpuThrottlingReader(cgroupRoot), Duration.ofMillis(10));
		final List<JmsListenerBulkheadPermit> permits = new ArrayList<>();
		try {
			final JmsListenerBulkhead bulkhead = registry.getBulkhead(JmsListenerBulkheadProperties.DEFAULT_GROUP);
			final int staticLimit = properties.getActualMaxInFlight();
			for (int permit = 0; permit < staticLimit; permit++) {
				permits.add(bulkhead.acquire(null, "queue", Duration.ofMillis(10), () -> false));
			}
			final AtomicLong periods = new AtomicLong();
			// Every poll adds fully throttled periods, so every window sees throttling.
			Assertions.assertTrue(TestHelper.waitUntilValid(() -> {
				final long currentPeriods = periods.addAndGet(10L);
				try {
					// Written aside and moved, so the updater never reads a partial file.
					final Path statistics = Files.writeString(cgroupRoot.resolve("cpu.stat.new"),
							"nr_periods " + currentPeriods + "\nnr_throttled " + currentPeriods + "\n", StandardCharsets.UTF_8);
					Files.move(statistics, cgroupRoot.resolve("cpu.stat"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				}
				catch (final IOException exception) {
					throw new UncheckedIOException(exception);
				}
				return bulkhead;
			}, lowered -> (lowered.getMaxInFlight() < staticLimit) && (JmsListenerBulkheadRegistryTest.gauge(meterRegistry,
					JmsListenerBulkheadRegistry.CPU_THROTTLED_RATIO_METRIC, JmsListenerBulkheadProperties.DEFAULT_GROUP) == 1D), TestHelper.LONG_WAIT, 20));
			// Stops the updater so the limit no longer moves, then checks one snapshot.
			registry.destroy();
			final int loweredLimit = bulkhead.getMaxInFlight();
			Assertions.assertTrue(loweredLimit < staticLimit);
			Assertions.assertEquals(loweredLimit,
					JmsListenerBulkheadRegistryTest.gauge(meterRegistry, JmsListenerBulkheadRegistry.MAX_IN_FLIGHT_METRIC, JmsListenerBulkheadProperties.DEFAULT_GROUP));
		}
		finally {
			for (final JmsListenerBulkheadPermit permit : permits) {
				permit.close();
			}
			registry.destroy();
		}
	}

}
