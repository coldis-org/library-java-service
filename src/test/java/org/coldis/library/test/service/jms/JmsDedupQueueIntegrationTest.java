package org.coldis.library.test.service.jms;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.coldis.library.service.jms.JmsDedupQueueServiceComponent;
import org.coldis.library.service.jms.JmsMessage;
import org.coldis.library.service.jms.MicrometerJmsSendThrottleMetrics;
import org.coldis.library.service.jms.JmsTemplateHelper;
import org.coldis.library.service.throttle.SynchronizedJmsSendThrottleConfiguration;
import org.coldis.library.service.throttle.SynchronizedThrottle;
import org.coldis.library.test.StartTestWithContainerExtension;
import org.coldis.library.test.TestHelper;
import org.coldis.library.test.TestWithContainer;
import org.coldis.library.test.service.ContainerTestHelper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jms.core.JmsTemplate;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.jms.Message;

/**
 * Manual dedup queue, through the real broker: what an Artemis move produces
 * (messages on the dedup queue carrying their origin) goes back to the origin
 * once per stale-filter key.
 */
@TestWithContainer(reuse = true, stopDelay = ContainerTestHelper.CONTAINER_STOP_DELAY_SECONDS)
@ExtendWith(StartTestWithContainerExtension.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@DisplayName("Dedup queue")
public class JmsDedupQueueIntegrationTest extends ContainerTestHelper {

	/**
	 * Random.
	 */
	private static final Random RANDOM = new Random();

	/**
	 * JMS template.
	 */
	@Autowired
	private JmsTemplate jmsTemplate;

	/**
	 * JMS template helper.
	 */
	@Autowired
	private JmsTemplateHelper jmsTemplateHelper;

	/**
	 * Dedup queue component.
	 */
	@Autowired
	private JmsDedupQueueServiceComponent dedupQueueComponent;

	/**
	 * Meter registry (the send throttle's skipped-sends metric).
	 */
	@Autowired
	private MeterRegistry meterRegistry;

	/**
	 * The context's synchronized throttle.
	 */
	@Autowired
	private SynchronizedThrottle synchronizedThrottle;

	/**
	 * Sends a message to the dedup queue as an Artemis move would leave it.
	 *
	 * @param payload Payload.
	 * @param key     Stale-filter key, or null.
	 */
	private void moveToDedupQueue(
			final String payload,
			final String key) {
		this.moveToDedupQueue(payload, key, null);
	}

	/**
	 * Sends a message to the dedup queue as an Artemis move would leave it,
	 * posted at the given wall-clock time (as a message that waited in a lagged
	 * queue keeps its original posting time).
	 *
	 * @param payload  Payload.
	 * @param key      Stale-filter key, or null.
	 * @param postedAt Wall-clock epoch millis the message was posted at, or null
	 *                     for now.
	 */
	private void moveToDedupQueue(
			final String payload,
			final String key,
			final Long postedAt) {
		final Map<String, Object> properties = new HashMap<>();
		if (postedAt != null) {
			properties.put(JmsMessage.STALE_FILTER_POSTED_AT_PROPERTY, postedAt);
		}
		properties.put(JmsDedupQueueServiceComponent.ORIGIN_ADDRESS_PROPERTY, JmsDedupQueueTestListener.ORIGIN_QUEUE);
		properties.put("payloadKey", payload);
		this.jmsTemplateHelper.send(this.jmsTemplate,
				new JmsMessage<String>().withDestination("dedup/test").withStaleFilterKey(key).withProperties(properties).withMessage(payload));
	}

	/**
	 * Sends skipped by the send throttle so far for a destination.
	 *
	 * @param  destination Destination.
	 * @return             The skipped sends.
	 */
	private double skippedSendsTo(
			final String destination) {
		return this.meterRegistry.find(MicrometerJmsSendThrottleMetrics.SKIPPED_SENDS_COUNTER_NAME).tag("destination", destination).counters().stream()
				.mapToDouble(counter -> counter.count()).sum();
	}

	/**
	 * Received messages of this run.
	 *
	 * @param  run Run prefix.
	 * @return     The messages.
	 */
	private static List<String> receivedOf(
			final String run) {
		return JmsDedupQueueTestListener.getReceivedMessages().stream().filter(message -> message.startsWith(run)).toList();
	}

	/**
	 * Tests that moved messages go back to their origin once per stale-filter
	 * key, and unkeyed ones every time.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Moved messages go back to their origin once per stale-filter key")
	public void testRoutesBackOncePerKey() throws Exception {
		final String run = "run-" + JmsDedupQueueIntegrationTest.RANDOM.nextLong() + "-";
		final double skippedBefore = this.skippedSendsTo(JmsDedupQueueTestListener.ORIGIN_QUEUE);
		// Distinct payloads with the same key: exactly one of them survives.
		// Posted "in the future", so the stale filter can never supersede them: only the throttle may drop
		// them (the old-copies test covers the stale filter dropping copies).
		final long notStale = System.currentTimeMillis() + Duration.ofHours(1).toMillis();
		this.moveToDedupQueue(run + "first-1", run + "first", notStale);
		this.moveToDedupQueue(run + "first-2", run + "first", notStale);
		this.moveToDedupQueue(run + "first-3", run + "first", notStale);
		this.moveToDedupQueue(run + "second", run + "second");
		this.moveToDedupQueue(run + "unkeyed", null);
		this.moveToDedupQueue(run + "unkeyed", null);

		Assertions.assertTrue(TestHelper.waitUntilValid(() -> JmsDedupQueueIntegrationTest.receivedOf(run), messages -> messages.size() >= 4,
				TestHelper.VERY_LONG_WAIT, TestHelper.SHORT_WAIT));
		// Nothing more arrives: the two later copies of "first" were dropped at send.
		Assertions.assertFalse(TestHelper.waitUntilValid(() -> JmsDedupQueueIntegrationTest.receivedOf(run), messages -> messages.size() > 4,
				TestHelper.REGULAR_WAIT, TestHelper.SHORT_WAIT));
		final List<String> received = JmsDedupQueueIntegrationTest.receivedOf(run);
		Assertions.assertEquals(1, received.stream().filter(message -> message.startsWith(run + "first-")).count());
		// The two later copies were dropped at send by the throttle (its skipped-sends metric), not by
		// the stale filter, and the key is held by the synchronized throttle.
		Assertions.assertEquals(2.0, this.skippedSendsTo(JmsDedupQueueTestListener.ORIGIN_QUEUE) - skippedBefore);
		Assertions.assertNull(this.synchronizedThrottle.tryAcquire(SynchronizedJmsSendThrottleConfiguration.THROTTLE_NAME,
				JmsDedupQueueTestListener.ORIGIN_QUEUE + "\u0000" + JmsDedupQueueServiceComponent.THROTTLE_KEY_PREFIX + run + "first", Duration.ofHours(2)));
		Assertions.assertEquals(1, received.stream().filter((run + "second")::equals).count());
		Assertions.assertEquals(2, received.stream().filter((run + "unkeyed")::equals).count());
	}

	/**
	 * Tests that copies keyed only by a last-value key (no stale-filter key) go
	 * back once.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Copies keyed only by a last-value key go back once")
	public void testRoutesBackOncePerLastValueKey() throws Exception {
		final String run = "lv-" + JmsDedupQueueIntegrationTest.RANDOM.nextLong() + "-";
		for (int copy = 1; copy <= 3; copy++) {
			final Map<String, Object> properties = new HashMap<>();
			properties.put(JmsDedupQueueServiceComponent.ORIGIN_ADDRESS_PROPERTY, JmsDedupQueueTestListener.ORIGIN_QUEUE);
			this.jmsTemplateHelper.send(this.jmsTemplate, new JmsMessage<String>().withDestination("dedup/test").withLastValueKey(run + "key")
					.withProperties(properties).withMessage(run + "copy-" + copy));
		}

		Assertions.assertTrue(TestHelper.waitUntilValid(() -> JmsDedupQueueIntegrationTest.receivedOf(run), messages -> !messages.isEmpty(),
				TestHelper.VERY_LONG_WAIT, TestHelper.SHORT_WAIT));
		Assertions.assertFalse(TestHelper.waitUntilValid(() -> JmsDedupQueueIntegrationTest.receivedOf(run), messages -> messages.size() > 1,
				TestHelper.REGULAR_WAIT, TestHelper.SHORT_WAIT));
		Assertions.assertEquals(1, JmsDedupQueueIntegrationTest.receivedOf(run).size());
	}

	/**
	 * Tests the re-post a keyed and an unkeyed message get.
	 */
	@Test
	@DisplayName("A keyed re-post is throttled by its key and spread; an unkeyed one only spread")
	public void testBuildRepost() {
		final JmsMessage<Object> keyed = JmsDedupQueueServiceComponent.buildRepost("origin", 42L, "42", null, Duration.ofHours(2), Duration.ofHours(1), true);
		Assertions.assertEquals("origin", keyed.getDestination());
		Assertions.assertEquals(42L, keyed.getMessage());
		Assertions.assertEquals("42", keyed.getStaleFilterKey());
		Assertions.assertEquals(JmsDedupQueueServiceComponent.THROTTLE_KEY_PREFIX + "42", keyed.getThrottleKey());
		Assertions.assertEquals(Duration.ofHours(2), keyed.getThrottleInterval());
		Assertions.assertEquals(Boolean.TRUE, keyed.getThrottleSynchronized());
		Assertions.assertEquals(Duration.ofHours(1), keyed.getRandomDelay());

		final JmsMessage<Object> unkeyed = JmsDedupQueueServiceComponent.buildRepost("origin", 42L, null, null, Duration.ofHours(2), Duration.ofHours(1), true);
		Assertions.assertNull(unkeyed.getThrottleKey());
		Assertions.assertNull(unkeyed.getThrottleInterval());
		Assertions.assertNull(unkeyed.getThrottleSynchronized());
		Assertions.assertEquals(Duration.ofHours(1), unkeyed.getRandomDelay());

		// Without a stale-filter key, the last-value key dedups (and is kept on the re-post).
		final JmsMessage<Object> lastValueKeyed = JmsDedupQueueServiceComponent.buildRepost("origin", 42L, null, "lv-42", Duration.ofHours(2),
				Duration.ofHours(1), true);
		Assertions.assertEquals(JmsDedupQueueServiceComponent.THROTTLE_KEY_PREFIX + "lv-42", lastValueKeyed.getThrottleKey());
		Assertions.assertEquals("lv-42", lastValueKeyed.getLastValueKey());
		Assertions.assertNull(lastValueKeyed.getStaleFilterKey());
		// With both, the stale-filter key dedups.
		Assertions.assertEquals(JmsDedupQueueServiceComponent.THROTTLE_KEY_PREFIX + "42",
				JmsDedupQueueServiceComponent.buildRepost("origin", 42L, "42", "lv-42", Duration.ofHours(2), Duration.ofHours(1), true).getThrottleKey());
	}


	/**
	 * A real JMS message with the given string properties, as a moved message
	 * would carry them.
	 *
	 * @param  properties String properties.
	 * @return            The message.
	 */
	private Message movedMessage(
			final Map<String, String> properties) {
		return this.jmsTemplate.execute(session -> {
			final Message message = session.createTextMessage("refused");
			for (final Map.Entry<String, String> property : properties.entrySet()) {
				message.setStringProperty(property.getKey(), property.getValue());
			}
			return message;
		});
	}

	/**
	 * Tests that old copies of a key, as a real drain moves them (posted long
	 * before they are processed), still go back once. Which mechanism drops the
	 * later copies does not matter here: the stale filter on the dedup listener
	 * (the first copy's key was processed after they were posted) or the send
	 * throttle.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Old copies of a key, as a real drain moves them, go back once")
	public void testRoutesBackOncePerKeyForOldCopies() throws Exception {
		final String run = "old-" + JmsDedupQueueIntegrationTest.RANDOM.nextLong() + "-";
		final long anHourAgo = System.currentTimeMillis() - Duration.ofHours(1).toMillis();
		this.moveToDedupQueue(run + "copy-1", run + "key", anHourAgo);
		this.moveToDedupQueue(run + "copy-2", run + "key", anHourAgo + 1);
		this.moveToDedupQueue(run + "copy-3", run + "key", anHourAgo + 2);

		Assertions.assertTrue(TestHelper.waitUntilValid(() -> JmsDedupQueueIntegrationTest.receivedOf(run), messages -> !messages.isEmpty(),
				TestHelper.VERY_LONG_WAIT, TestHelper.SHORT_WAIT));
		Assertions.assertFalse(TestHelper.waitUntilValid(() -> JmsDedupQueueIntegrationTest.receivedOf(run), messages -> messages.size() > 1,
				TestHelper.REGULAR_WAIT, TestHelper.SHORT_WAIT));
		Assertions.assertEquals(1, JmsDedupQueueIntegrationTest.receivedOf(run).size());
	}

	/**
	 * Tests that a message without an origin, with an origin outside the allowed
	 * prefixes, or pointing at the dedup queue itself fails before being read or
	 * re-posted.
	 */
	@Test
	@DisplayName("A message without an allowed origin, or pointing at the dedup queue, fails and is not re-posted")
	public void testRefusesMissingAndDisallowedOrigins() {
		for (final Map<String, String> properties : List.of(Map.<String, String>of(),
				Map.of(JmsDedupQueueServiceComponent.ORIGIN_ADDRESS_PROPERTY, "other/queue"),
				Map.of(JmsDedupQueueServiceComponent.ORIGIN_ADDRESS_PROPERTY, "dedup/test"))) {
			Assertions.assertThrows(IllegalStateException.class,
					() -> this.dedupQueueComponent.repost(this.movedMessage(properties), this.jmsTemplate), properties.toString());
		}
	}

}
