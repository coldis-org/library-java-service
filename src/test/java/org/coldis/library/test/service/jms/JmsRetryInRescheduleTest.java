package org.coldis.library.test.service.jms;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

import org.apache.activemq.artemis.api.core.management.ResourceNames;
import org.apache.activemq.artemis.api.jms.management.JMSManagementHelper;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.coldis.library.exception.BusinessException;
import org.coldis.library.model.SimpleMessage;
import org.coldis.library.service.jms.ExtendedMessagingMessageListenerAdapter;
import org.coldis.library.service.jms.JmsConfigurationHelper;
import org.coldis.library.service.jms.JmsConverterProperties;
import org.coldis.library.service.jms.JmsListenerBulkheadGroupProperties;
import org.coldis.library.service.jms.JmsListenerBulkheadRegistry;
import org.coldis.library.service.jms.JmsMessage;
import org.coldis.library.service.jms.JmsMessageHelper;
import org.coldis.library.service.jms.JmsRetryInRescheduleProperties;
import org.coldis.library.test.StartTestWithContainerExtension;
import org.coldis.library.test.TestHelper;
import org.coldis.library.test.TestWithContainer;
import org.coldis.library.test.service.ContainerTestHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.jms.ConnectionFactoryUnwrapper;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.ApplicationContext;
import org.springframework.jms.config.DefaultJmsListenerContainerFactory;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.jms.listener.DefaultMessageListenerContainer;
import org.springframework.jms.listener.adapter.ListenerExecutionFailedException;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.jms.Connection;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.DeliveryMode;
import jakarta.jms.Message;
import jakarta.jms.MessageConsumer;
import jakarta.jms.QueueConnection;
import jakarta.jms.QueueRequestor;
import jakarta.jms.QueueSession;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;

/**
 * Retry in reschedule of the listener adapter against the broker: a handler
 * failure with a retry in above the threshold sends the message again with a
 * scheduled delivery and acknowledges the original (the permit released at
 * once, the handler not invoked again before the delay); a retry in at the
 * threshold, or a message rescheduled the maximum times, follows the broker
 * redelivery; in a transacted session the copy and the acknowledgement are one
 * commit. Containers and properties are built in the test, so the shared
 * context's listeners and properties are untouched.
 */
@TestWithContainer(reuse = true, stopDelay = ContainerTestHelper.CONTAINER_STOP_DELAY_SECONDS)
@ExtendWith(StartTestWithContainerExtension.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@DisplayName("JMS listener — retry in reschedule")
public class JmsRetryInRescheduleTest extends ContainerTestHelper {

	/**
	 * Retry in of a downstream throttle answer (the Retry-After of the incident:
	 * about 23 hours).
	 */
	private static final Duration LONG_RETRY_IN = Duration.ofSeconds(83075);

	/**
	 * Test property kept on the copies.
	 */
	private static final String TEST_PROPERTY = "retryInRescheduleTest";

	/**
	 * A delivery seen by a test handler.
	 *
	 * @param receivedAt            When the handler ran (wall-clock epoch
	 *                                  millis).
	 * @param deliveryCount         Delivery count.
	 * @param reschedule            Reschedule property (null when absent).
	 * @param scheduledDeliveryTime Scheduled delivery time (null when absent).
	 * @param postedAt              Stale filter posted-at property (null when
	 *                                  absent).
	 * @param timestamp             JMS timestamp.
	 * @param text                  Text body.
	 * @param testProperty          Test property.
	 * @param correlationId         Correlation id.
	 * @param type                  JMS type.
	 * @param priority              Priority.
	 * @param deliveryMode          Delivery mode.
	 * @param asyncHop              Async hop property (null when absent).
	 */
	private record Delivery(
			long receivedAt,
			int deliveryCount,
			Long reschedule,
			Long scheduledDeliveryTime,
			Long postedAt,
			long timestamp,
			String text,
			String testProperty,
			String correlationId,
			String type,
			int priority,
			int deliveryMode,
			Long asyncHop
	) {

		/**
		 * Reads a delivery from a message.
		 *
		 * @param  message   Message.
		 * @return           The delivery.
		 * @throws Exception If the message cannot be read.
		 */
		static Delivery of(
				final Message message) throws Exception {
			return new Delivery(System.currentTimeMillis(), message.getIntProperty("JMSXDeliveryCount"),
					(Long) message.getObjectProperty(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_COUNT_PARAMETER),
					(Long) message.getObjectProperty(org.apache.activemq.artemis.api.core.Message.HDR_SCHEDULED_DELIVERY_TIME.toString()),
					(Long) message.getObjectProperty(JmsMessage.STALE_FILTER_POSTED_AT_PROPERTY), message.getJMSTimestamp(),
					((TextMessage) message).getText(), message.getStringProperty(JmsRetryInRescheduleTest.TEST_PROPERTY), message.getJMSCorrelationID(),
					message.getJMSType(), message.getJMSPriority(), message.getJMSDeliveryMode(),
					JmsMessageHelper.getLongProperty(message, ExtendedMessagingMessageListenerAdapter.CURRENT_ASYNC_HOP_PARAMETER, null));
		}

	}

	/**
	 * Connection factory (pooled; unwrapped for the containers).
	 */
	@Autowired
	private ConnectionFactory connectionFactory;

	/**
	 * JMS template.
	 */
	@Autowired
	private JmsTemplate jmsTemplate;

	/**
	 * JMS converter properties (the application bean: its retry in reschedule
	 * settings are the defaults, as bound from the properties).
	 */
	@Autowired
	private JmsConverterProperties jmsConverterProperties;

	/**
	 * JMS topic template.
	 */
	@Autowired
	@Qualifier("jmsTopicTemplate")
	private JmsTemplate jmsTopicTemplate;

	/**
	 * Meter registry.
	 */
	@Autowired
	private MeterRegistry meterRegistry;

	/**
	 * Application context.
	 */
	@Autowired
	private ApplicationContext applicationContext;

	/**
	 * Containers created by the current test.
	 */
	private final List<DefaultMessageListenerContainer> listenerContainers = new CopyOnWriteArrayList<>();

	/**
	 * Helpers (executors) created by the current test.
	 */
	private final List<JmsConfigurationHelper> helpers = new CopyOnWriteArrayList<>();

	/**
	 * Shuts the containers and executors down.
	 */
	@AfterEach
	public void cleanUp() {
		this.listenerContainers.forEach(DefaultMessageListenerContainer::shutdown);
		this.helpers.forEach(JmsListenerBulkheadTestSupport::shutdownExecutor);
		this.listenerContainers.clear();
		this.helpers.clear();
	}

	/**
	 * Creates a queue name.
	 *
	 * @param  scenario Scenario.
	 * @return          The queue name.
	 */
	private static String createQueue(
			final String scenario) {
		return "retry-in-reschedule/" + scenario + "/" + System.nanoTime();
	}

	/**
	 * Creates converter properties with reschedule settings (the shared bean is
	 * left untouched).
	 *
	 * @param  threshold          Threshold.
	 * @param  maximumDelay       Maximum delay.
	 * @param  maximumReschedules Maximum reschedules.
	 * @return                    The properties.
	 */
	private static JmsConverterProperties createProperties(
			final Duration threshold,
			final Duration maximumDelay,
			final Long maximumReschedules) {
		final JmsConverterProperties properties = new JmsConverterProperties();
		final JmsRetryInRescheduleProperties rescheduleProperties = new JmsRetryInRescheduleProperties();
		rescheduleProperties.setThreshold(threshold);
		rescheduleProperties.setMaximumDelay(maximumDelay);
		rescheduleProperties.setMaximumReschedules(maximumReschedules);
		properties.setRetryInReschedule(rescheduleProperties);
		return properties;
	}

	/**
	 * Creates a throttle failure with a retry in.
	 *
	 * @param  retryIn Retry in.
	 * @return         The failure.
	 */
	private static BusinessException createThrottleFailure(
			final Duration retryIn) {
		return new BusinessException(List.of(new SimpleMessage("test.throttled")), 429, retryIn, null);
	}

	/**
	 * Creates (not started) a container of a queue, in a bulkhead group limited
	 * to one handler.
	 *
	 * @param  group      Bulkhead group.
	 * @param  registry   Bulkhead registry (may be null).
	 * @param  queue      Queue.
	 * @param  properties Converter properties.
	 * @param  handler    Handler.
	 * @return            The container.
	 */
	private DefaultMessageListenerContainer createContainer(
			final String group,
			final JmsListenerBulkheadRegistry registry,
			final String queue,
			final JmsConverterProperties properties,
			final JmsListenerBulkheadTestSupport.MessageHandler handler) {
		final JmsConfigurationHelper helper = JmsListenerBulkheadTestSupport.createUnboundedHelper(group);
		this.helpers.add(helper);
		final DefaultMessageListenerContainer listenerContainer = JmsListenerBulkheadTestSupport.createContainer(
				JmsListenerBulkheadTestSupport.createFactory(helper, ConnectionFactoryUnwrapper.unwrap(this.connectionFactory), group),
				JmsListenerBulkheadTestSupport.createEndpoint(queue + "/" + System.nanoTime(), queue, "1", handler, properties, this.meterRegistry, registry));
		this.listenerContainers.add(listenerContainer);
		return listenerContainer;
	}

	/**
	 * Creates a bulkhead registry with one group limited to one handler.
	 *
	 * @param  group Group.
	 * @return       The registry.
	 */
	private JmsListenerBulkheadRegistry createRegistry(
			final String group) {
		final JmsListenerBulkheadGroupProperties groupProperties = new JmsListenerBulkheadGroupProperties();
		groupProperties.setMaxInFlight(1);
		return JmsListenerBulkheadTestSupport.createRegistry(group, groupProperties, this.applicationContext.getBeanProvider(MeterRegistry.class));
	}

	/**
	 * Sends a text message with the test property (and the given extra
	 * properties).
	 *
	 * @param queue              Queue.
	 * @param text               Text.
	 * @param staleFilterKey     Stale filter key (may be null).
	 * @param duplicateDetection Duplicate detection id (may be null).
	 */
	private void send(
			final String queue,
			final String text,
			final String staleFilterKey,
			final String duplicateDetection) {
		this.jmsTemplate.convertAndSend(queue, text, message -> {
			message.setStringProperty(JmsRetryInRescheduleTest.TEST_PROPERTY, text);
			if (staleFilterKey != null) {
				message.setStringProperty(JmsMessage.STALE_FILTER_KEY_PROPERTY, staleFilterKey);
			}
			if (duplicateDetection != null) {
				message.setStringProperty(org.apache.activemq.artemis.api.core.Message.HDR_DUPLICATE_DETECTION_ID.toString(), duplicateDetection);
			}
			return message;
		});
	}

	/**
	 * Gets the messages of a queue waiting for their scheduled delivery.
	 *
	 * @param  queue Queue.
	 * @return       The scheduled messages count.
	 */
	private long getScheduledCount(
			final String queue) {
		try (QueueConnection connection = ((ActiveMQConnectionFactory) ConnectionFactoryUnwrapper.unwrap(this.connectionFactory))
				.createQueueConnection();
				QueueSession session = connection.createQueueSession(false, Session.AUTO_ACKNOWLEDGE)) {
			final QueueRequestor requestor = new QueueRequestor(session, session.createQueue("activemq.management"));
			connection.start();
			final Message request = session.createMessage();
			JMSManagementHelper.putAttribute(request, ResourceNames.QUEUE + queue, "scheduledCount");
			final Message reply = requestor.request(request);
			Assertions.assertTrue(JMSManagementHelper.hasOperationSucceeded(reply));
			return ((Number) JMSManagementHelper.getResult(reply)).longValue();
		}
		catch (final Exception exception) {
			throw new IllegalStateException(exception);
		}
	}

	/**
	 * Gets a counter of a queue.
	 *
	 * @param  metricName Metric name.
	 * @param  queue      Queue.
	 * @param  tags       Extra tags (key, value pairs).
	 * @return            The count.
	 */
	private double getCount(
			final String metricName,
			final String queue,
			final String... tags) {
		final Counter counter = this.meterRegistry.find(metricName).tag("destination", queue).tags(tags).counter();
		return (counter == null ? 0D : counter.count());
	}

	/**
	 * Asserts that a queue is empty and none of its messages was dead-lettered.
	 *
	 * @param queue Queue.
	 */
	private void assertQueueEmptyAndNotDeadLettered(
			final String queue) {
		final JmsTemplate receiveTemplate = new JmsTemplate(this.connectionFactory);
		receiveTemplate.setReceiveTimeout(TestHelper.VERY_SHORT_WAIT);
		Assertions.assertNull(receiveTemplate.receive(queue), queue);
		Assertions.assertNull(receiveTemplate.receiveSelected("DLQ", "_AMQ_ORIG_ADDRESS = '" + queue + "'"), queue);
		Assertions.assertEquals(0L, this.getScheduledCount(queue));
	}

	/**
	 * Asserts that a list settles at a size.
	 *
	 * @param  deliveries   Deliveries.
	 * @param  expectedSize Expected size.
	 * @throws Exception    If the wait fails.
	 */
	private static void assertSettles(
			final List<Delivery> deliveries,
			final int expectedSize) throws Exception {
		JmsListenerBulkheadTestSupport.waitUntil(() -> deliveries.size() >= expectedSize, expectedSize + " deliveries");
		final Predicate<Integer> moreThanExpected = size -> size > expectedSize;
		Assertions.assertFalse(TestHelper.waitUntilValid(deliveries::size, moreThanExpected, TestHelper.REGULAR_WAIT, TestHelper.SHORT_WAIT));
	}

	/**
	 * Tests that a failure with a retry in above the threshold reschedules the
	 * message: the original is acknowledged and the permit released at once, the
	 * handler is not invoked again before the delay (the maximum delay, as the
	 * retry in is longer), and the copy keeps body, properties and posted-at,
	 * without the duplicate detection id (or the broker would drop it).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("A retry in above the threshold reschedules the message after the maximum delay, with its counter, permit released at once")
	public void testLongRetryInReschedules() throws Exception {
		final String group = "reschedule-" + System.nanoTime();
		final String queue = JmsRetryInRescheduleTest.createQueue("long");
		final Duration maximumDelay = Duration.ofSeconds(3);
		final JmsListenerBulkheadRegistry registry = this.createRegistry(group);
		final List<Delivery> deliveries = new CopyOnWriteArrayList<>();
		final DefaultMessageListenerContainer listenerContainer = this.createContainer(group, registry, queue,
				JmsRetryInRescheduleTest.createProperties(Duration.ofSeconds(1), maximumDelay, 30L), message -> {
					deliveries.add(Delivery.of(message));
					if (deliveries.size() == 1) {
						throw JmsRetryInRescheduleTest.createThrottleFailure(JmsRetryInRescheduleTest.LONG_RETRY_IN);
					}
				});
		final JmsTemplate prioritizedTemplate = new JmsTemplate(this.connectionFactory);
		prioritizedTemplate.setExplicitQosEnabled(true);
		prioritizedTemplate.setPriority(7);
		prioritizedTemplate.setDeliveryPersistent(true);
		prioritizedTemplate.convertAndSend(queue, "long", message -> {
			message.setStringProperty(JmsRetryInRescheduleTest.TEST_PROPERTY, "long");
			message.setStringProperty(JmsMessage.STALE_FILTER_KEY_PROPERTY, "long-key");
			message.setStringProperty(org.apache.activemq.artemis.api.core.Message.HDR_DUPLICATE_DETECTION_ID.toString(), "long-" + System.nanoTime());
			message.setJMSCorrelationID("long-correlation");
			message.setJMSType("long-type");
			message.setLongProperty(ExtendedMessagingMessageListenerAdapter.CURRENT_ASYNC_HOP_PARAMETER, 3L);
			return message;
		});
		listenerContainer.start();

		// The original is acknowledged and its copy scheduled; the permit is free
		// while the copy waits.
		JmsListenerBulkheadTestSupport.waitUntil(() -> this.getScheduledCount(queue) == 1L, "copy scheduled");
		Assertions.assertEquals(1, deliveries.size());
		JmsListenerBulkheadTestSupport.waitUntil(() -> registry.getBulkhead(group).getInFlight() == 0, Duration.ofSeconds(1), "permit released");
		Assertions.assertEquals(1, deliveries.size());
		Assertions.assertEquals(1D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULED_METRIC, queue));

		// The copy is handled once, after the maximum delay.
		JmsRetryInRescheduleTest.assertSettles(deliveries, 2);
		final Delivery original = deliveries.get(0);
		final Delivery copy = deliveries.get(1);
		Assertions.assertNull(original.reschedule());
		Assertions.assertEquals(1L, copy.reschedule());
		Assertions.assertEquals(1, copy.deliveryCount());
		Assertions.assertTrue(copy.receivedAt() >= (original.receivedAt() + maximumDelay.toMillis()),
				"copy handled after the maximum delay: " + (copy.receivedAt() - original.receivedAt()) + " ms");
		Assertions.assertTrue(copy.scheduledDeliveryTime() >= (original.receivedAt() + maximumDelay.toMillis()));
		Assertions.assertTrue(copy.scheduledDeliveryTime() <= (original.receivedAt() + maximumDelay.toMillis() + TestHelper.REGULAR_WAIT));
		Assertions.assertEquals("long", copy.text());
		Assertions.assertEquals("long", copy.testProperty());
		Assertions.assertEquals(original.timestamp(), copy.postedAt());
		Assertions.assertEquals("long-correlation", copy.correlationId());
		Assertions.assertEquals("long-type", copy.type());
		Assertions.assertEquals(7, original.priority());
		Assertions.assertEquals(original.priority(), copy.priority());
		Assertions.assertEquals(DeliveryMode.PERSISTENT, copy.deliveryMode());
		Assertions.assertEquals(3L, copy.asyncHop());
		Assertions.assertEquals(0D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_SKIPPED_METRIC, queue, "reason", "failed"));
		this.assertQueueEmptyAndNotDeadLettered(queue);
	}

	/**
	 * Tests that a failure with a retry in at the threshold (the core default
	 * retry in, with the default threshold) follows the broker redelivery as
	 * before.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("A retry in at the threshold follows the broker redelivery as before")
	public void testShortRetryInRedelivers() throws Exception {
		Assertions.assertTrue(this.jmsConverterProperties.getRetryInReschedule().getEnabled());
		Assertions.assertEquals(JmsRetryInRescheduleProperties.DEFAULT_THRESHOLD, this.jmsConverterProperties.getRetryInReschedule().getThreshold());
		Assertions.assertEquals(JmsRetryInRescheduleProperties.DEFAULT_THRESHOLD, BusinessException.DEFAULT_RETRY_IN);
		final String group = "redeliver-" + System.nanoTime();
		final String queue = JmsRetryInRescheduleTest.createQueue("short");
		final List<Delivery> deliveries = new CopyOnWriteArrayList<>();
		final DefaultMessageListenerContainer listenerContainer = this.createContainer(group, this.createRegistry(group), queue,
				this.jmsConverterProperties, message -> {
					deliveries.add(Delivery.of(message));
					if (deliveries.size() == 1) {
						throw JmsRetryInRescheduleTest.createThrottleFailure(BusinessException.DEFAULT_RETRY_IN);
					}
				});
		this.send(queue, "short", null, null);
		listenerContainer.start();
		JmsRetryInRescheduleTest.assertSettles(deliveries, 2);
		Assertions.assertEquals(2, deliveries.get(1).deliveryCount());
		Assertions.assertNull(deliveries.get(1).reschedule());
		Assertions.assertEquals(0D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULED_METRIC, queue));
		Assertions.assertNull(this.meterRegistry.find(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_SKIPPED_METRIC).tag("destination", queue)
				.counter());
		this.assertQueueEmptyAndNotDeadLettered(queue);
	}

	/**
	 * Tests that a message rescheduled the maximum times follows the broker
	 * redelivery, keeping its counter.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("A message rescheduled the maximum times follows the broker redelivery")
	public void testMaximumReschedulesRedelivers() throws Exception {
		final String group = "maximum-" + System.nanoTime();
		final String queue = JmsRetryInRescheduleTest.createQueue("maximum");
		final List<Delivery> deliveries = new CopyOnWriteArrayList<>();
		final DefaultMessageListenerContainer listenerContainer = this.createContainer(group, this.createRegistry(group), queue,
				JmsRetryInRescheduleTest.createProperties(Duration.ofSeconds(1), Duration.ofSeconds(1), 1L), message -> {
					deliveries.add(Delivery.of(message));
					if (deliveries.size() <= 2) {
						throw JmsRetryInRescheduleTest.createThrottleFailure(JmsRetryInRescheduleTest.LONG_RETRY_IN);
					}
				});
		this.send(queue, "maximum", null, null);
		listenerContainer.start();
		JmsRetryInRescheduleTest.assertSettles(deliveries, 3);

		// Rescheduled once, then redelivered by the broker.
		Assertions.assertEquals(List.of(1, 1, 2), deliveries.stream().map(Delivery::deliveryCount).toList());
		Assertions.assertNull(deliveries.get(0).reschedule());
		Assertions.assertEquals(1L, deliveries.get(1).reschedule());
		Assertions.assertEquals(1L, deliveries.get(2).reschedule());
		Assertions.assertEquals(1D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULED_METRIC, queue));
		Assertions.assertEquals(1D,
				this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_SKIPPED_METRIC, queue, "reason", "maximum-reschedules"));
		this.assertQueueEmptyAndNotDeadLettered(queue);
	}

	/**
	 * Tests that, in a transacted session, the copy and the acknowledgement are
	 * one commit: a rollback discards the copy and redelivers the original, and a
	 * commit schedules the copy and removes the original.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("In a transacted session the copy and the acknowledgement are one commit")
	public void testTransactedRescheduleIsAtomic() throws Exception {
		final String queue = JmsRetryInRescheduleTest.createQueue("transacted");
		final DefaultMessageListenerContainer listenerContainer = this.createContainer("transacted-" + System.nanoTime(), null, queue,
				JmsRetryInRescheduleTest.createProperties(Duration.ofSeconds(1), Duration.ofSeconds(3), 30L), message -> {
					throw JmsRetryInRescheduleTest.createThrottleFailure(JmsRetryInRescheduleTest.LONG_RETRY_IN);
				});
		final ExtendedMessagingMessageListenerAdapter adapter = (ExtendedMessagingMessageListenerAdapter) listenerContainer.getMessageListener();
		final JmsTemplate expiringTemplate = new JmsTemplate(this.connectionFactory);
		expiringTemplate.setExplicitQosEnabled(true);
		expiringTemplate.setTimeToLive(Duration.ofMinutes(10).toMillis());
		expiringTemplate.convertAndSend(queue, "transacted");
		try (Connection connection = ConnectionFactoryUnwrapper.unwrap(this.connectionFactory).createConnection();
				Session session = connection.createSession(true, Session.SESSION_TRANSACTED);
				MessageConsumer consumer = session.createConsumer(session.createQueue(queue))) {
			connection.start();

			// Rolled back: the original comes back (the copy never does, see below).
			final Message original = consumer.receive(TestHelper.REGULAR_WAIT);
			adapter.onMessage(original, session);
			session.rollback();
			final Message redelivered = consumer.receive(JmsListenerBulkheadTestSupport.WAIT.toMillis());
			Assertions.assertNotNull(redelivered);
			Assertions.assertEquals(2, redelivered.getIntProperty("JMSXDeliveryCount"));
			Assertions.assertFalse(redelivered.propertyExists(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_COUNT_PARAMETER));

			// Committed: the copy is scheduled and the original gone.
			adapter.onMessage(redelivered, session);
			session.commit();
			Assertions.assertEquals(1L, this.getScheduledCount(queue));
			final Message copy = consumer.receive(JmsListenerBulkheadTestSupport.WAIT.toMillis());
			Assertions.assertNotNull(copy);
			Assertions.assertEquals(1L, copy.getLongProperty(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_COUNT_PARAMETER));
			Assertions.assertEquals(1, copy.getIntProperty("JMSXDeliveryCount"));
			Assertions.assertEquals("transacted", ((TextMessage) copy).getText());
			Assertions.assertTrue(original.getJMSExpiration() > 0);
			Assertions.assertTrue(Math.abs(copy.getJMSExpiration() - original.getJMSExpiration()) <= TestHelper.SHORT_WAIT,
					"copy keeps the original expiration");
			session.commit();

			// No other copy (the rolled back one) comes later.
			Assertions.assertNull(consumer.receive(TestHelper.REGULAR_WAIT));
		}
		this.assertQueueEmptyAndNotDeadLettered(queue);
	}

	/**
	 * Tests that a message with a last-value key follows the broker redelivery: a
	 * delayed copy would replace a newer same-key message still pending.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("A message with a last-value key follows the broker redelivery")
	public void testLastValueMessageRedelivers() throws Exception {
		final String group = "last-value-" + System.nanoTime();
		final String queue = JmsRetryInRescheduleTest.createQueue("last-value");
		final List<Delivery> deliveries = new CopyOnWriteArrayList<>();
		final DefaultMessageListenerContainer listenerContainer = this.createContainer(group, this.createRegistry(group), queue,
				JmsRetryInRescheduleTest.createProperties(Duration.ofSeconds(1), Duration.ofSeconds(1), 30L), message -> {
					deliveries.add(Delivery.of(message));
					if (deliveries.size() == 1) {
						throw JmsRetryInRescheduleTest.createThrottleFailure(JmsRetryInRescheduleTest.LONG_RETRY_IN);
					}
				});
		this.jmsTemplate.convertAndSend(queue, "last-value", message -> {
			message.setStringProperty(JmsRetryInRescheduleTest.TEST_PROPERTY, "last-value");
			message.setStringProperty(org.apache.activemq.artemis.api.core.Message.HDR_LAST_VALUE_NAME.toString(), "last-value-key");
			return message;
		});
		listenerContainer.start();
		JmsRetryInRescheduleTest.assertSettles(deliveries, 2);
		Assertions.assertEquals(2, deliveries.get(1).deliveryCount());
		Assertions.assertNull(deliveries.get(1).reschedule());
		Assertions.assertEquals(0D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULED_METRIC, queue));
		Assertions.assertEquals(1D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_SKIPPED_METRIC, queue, "reason", "last-value"));
		this.assertQueueEmptyAndNotDeadLettered(queue);
	}

	/**
	 * Tests that a copy that cannot be sent (here: a closed session) makes the
	 * adapter rethrow the listener failure, with the send failure as suppressed,
	 * so the broker redelivers the original.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("A copy that cannot be sent rethrows the failure and the broker redelivers the original")
	public void testFailedCopyRedelivers() throws Exception {
		final String queue = JmsRetryInRescheduleTest.createQueue("failed");
		final DefaultMessageListenerContainer listenerContainer = this.createContainer("failed-" + System.nanoTime(), null, queue,
				JmsRetryInRescheduleTest.createProperties(Duration.ofSeconds(1), Duration.ofSeconds(1), 30L), message -> {
					throw JmsRetryInRescheduleTest.createThrottleFailure(JmsRetryInRescheduleTest.LONG_RETRY_IN);
				});
		final ExtendedMessagingMessageListenerAdapter adapter = (ExtendedMessagingMessageListenerAdapter) listenerContainer.getMessageListener();
		this.send(queue, "failed", null, null);
		try (Connection connection = ConnectionFactoryUnwrapper.unwrap(this.connectionFactory).createConnection();
				Session session = connection.createSession(true, Session.SESSION_TRANSACTED);
				MessageConsumer consumer = session.createConsumer(session.createQueue(queue))) {
			connection.start();
			final Message original = consumer.receive(TestHelper.REGULAR_WAIT);
			final Session closedSession = connection.createSession(true, Session.SESSION_TRANSACTED);
			closedSession.close();
			final ListenerExecutionFailedException failure = Assertions.assertThrows(ListenerExecutionFailedException.class,
					() -> adapter.onMessage(original, closedSession));
			Assertions.assertEquals(1, failure.getSuppressed().length);
			Assertions.assertEquals(1D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_SKIPPED_METRIC, queue, "reason", "failed"));
			session.rollback();
			final Message redelivered = consumer.receive(JmsListenerBulkheadTestSupport.WAIT.toMillis());
			Assertions.assertNotNull(redelivered);
			Assertions.assertEquals(2, redelivered.getIntProperty("JMSXDeliveryCount"));
			session.commit();
		}
		this.assertQueueEmptyAndNotDeadLettered(queue);
	}

	/**
	 * Tests that a topic subscription listener is not rescheduled (sending to the
	 * topic would reach every subscription): the failure is rethrown.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("A topic subscription listener is not rescheduled: the failure is rethrown")
	public void testTopicNotRescheduled() throws Exception {
		final String topic = JmsRetryInRescheduleTest.createQueue("topic");
		final JmsConfigurationHelper helper = JmsListenerBulkheadTestSupport.createUnboundedHelper("topic");
		this.helpers.add(helper);
		final DefaultJmsListenerContainerFactory factory = JmsListenerBulkheadTestSupport.createFactory(helper,
				ConnectionFactoryUnwrapper.unwrap(this.connectionFactory), null);
		factory.setPubSubDomain(true);
		final DefaultMessageListenerContainer listenerContainer = JmsListenerBulkheadTestSupport.createContainer(factory,
				JmsListenerBulkheadTestSupport.createEndpoint(topic + "/" + System.nanoTime(), topic, "1", message -> {
					throw JmsRetryInRescheduleTest.createThrottleFailure(JmsRetryInRescheduleTest.LONG_RETRY_IN);
				}, JmsRetryInRescheduleTest.createProperties(Duration.ofSeconds(1), Duration.ofSeconds(1), 30L), this.meterRegistry, null));
		this.listenerContainers.add(listenerContainer);
		final ExtendedMessagingMessageListenerAdapter adapter = (ExtendedMessagingMessageListenerAdapter) listenerContainer.getMessageListener();
		try (Connection connection = ConnectionFactoryUnwrapper.unwrap(this.connectionFactory).createConnection();
				Session session = connection.createSession(true, Session.SESSION_TRANSACTED);
				MessageConsumer consumer = session.createConsumer(session.createTopic(topic))) {
			connection.start();
			this.jmsTopicTemplate.convertAndSend(topic, "topic");
			final Message original = consumer.receive(JmsListenerBulkheadTestSupport.WAIT.toMillis());
			Assertions.assertNotNull(original);
			Assertions.assertThrows(ListenerExecutionFailedException.class, () -> adapter.onMessage(original, session));
			session.commit();
		}
		Assertions.assertEquals(1D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_SKIPPED_METRIC, topic, "reason", "not-a-queue"));
		Assertions.assertEquals(0D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULED_METRIC, topic));
	}

	/**
	 * Tests the adapter without a listener container: a queue message is
	 * rescheduled to its own queue, a topic message is not (the failure is
	 * rethrown).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Without a listener container, a queue message is rescheduled to its queue and a topic message is not")
	public void testWithoutContainer() throws Exception {
		final String queue = JmsRetryInRescheduleTest.createQueue("no-container");
		final String topic = JmsRetryInRescheduleTest.createQueue("no-container-topic");
		final DefaultMessageListenerContainer listenerContainer = this.createContainer("no-container-" + System.nanoTime(), null, queue,
				JmsRetryInRescheduleTest.createProperties(Duration.ofSeconds(1), Duration.ofSeconds(1), 30L), message -> {
					throw JmsRetryInRescheduleTest.createThrottleFailure(JmsRetryInRescheduleTest.LONG_RETRY_IN);
				});
		final ExtendedMessagingMessageListenerAdapter adapter = (ExtendedMessagingMessageListenerAdapter) listenerContainer.getMessageListener();
		adapter.setListenerContainer(null);
		this.send(queue, "no-container", null, null);
		try (Connection connection = ConnectionFactoryUnwrapper.unwrap(this.connectionFactory).createConnection();
				Session session = connection.createSession(true, Session.SESSION_TRANSACTED);
				MessageConsumer queueConsumer = session.createConsumer(session.createQueue(queue));
				MessageConsumer topicConsumer = session.createConsumer(session.createTopic(topic))) {
			connection.start();

			// Queue message: rescheduled to the same queue.
			adapter.onMessage(queueConsumer.receive(TestHelper.REGULAR_WAIT), session);
			session.commit();
			final Message copy = queueConsumer.receive(JmsListenerBulkheadTestSupport.WAIT.toMillis());
			Assertions.assertNotNull(copy);
			Assertions.assertEquals(1L, copy.getLongProperty(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_COUNT_PARAMETER));
			session.commit();

			// Topic message: not rescheduled.
			this.jmsTopicTemplate.convertAndSend(topic, "no-container-topic");
			final Message topicMessage = topicConsumer.receive(JmsListenerBulkheadTestSupport.WAIT.toMillis());
			Assertions.assertNotNull(topicMessage);
			Assertions.assertThrows(ListenerExecutionFailedException.class, () -> adapter.onMessage(topicMessage, session));
			session.commit();
		}
		Assertions.assertEquals(1D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULED_METRIC, queue));
		Assertions.assertEquals(1D, this.getCount(ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_SKIPPED_METRIC, topic, "reason", "not-a-queue"));
		this.assertQueueEmptyAndNotDeadLettered(queue);
	}

	/**
	 * Tests that, in a non-transacted session, the copy is sent before the
	 * original is acknowledged: a failure between them (here a recover instead of
	 * the acknowledgement) delivers the message twice, never zero times.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("In a non-transacted session the copy is sent before the acknowledgement: no acknowledgement means two deliveries, not zero")
	public void testNonTransactedSendsCopyFirst() throws Exception {
		final String queue = JmsRetryInRescheduleTest.createQueue("non-transacted");
		final DefaultMessageListenerContainer listenerContainer = this.createContainer("non-transacted-" + System.nanoTime(), null, queue,
				JmsRetryInRescheduleTest.createProperties(Duration.ofSeconds(1), Duration.ofSeconds(1), 30L), message -> {
					throw JmsRetryInRescheduleTest.createThrottleFailure(JmsRetryInRescheduleTest.LONG_RETRY_IN);
				});
		final ExtendedMessagingMessageListenerAdapter adapter = (ExtendedMessagingMessageListenerAdapter) listenerContainer.getMessageListener();
		this.send(queue, "non-transacted", null, null);
		try (Connection connection = ConnectionFactoryUnwrapper.unwrap(this.connectionFactory).createConnection();
				Session session = connection.createSession(false, Session.CLIENT_ACKNOWLEDGE);
				MessageConsumer consumer = session.createConsumer(session.createQueue(queue))) {
			connection.start();
			final Message original = consumer.receive(TestHelper.REGULAR_WAIT);
			adapter.onMessage(original, session);
			session.recover();
			final Message firstDelivery = consumer.receive(JmsListenerBulkheadTestSupport.WAIT.toMillis());
			final Message secondDelivery = consumer.receive(JmsListenerBulkheadTestSupport.WAIT.toMillis());
			Assertions.assertNotNull(firstDelivery);
			Assertions.assertNotNull(secondDelivery);
			secondDelivery.acknowledge();
			Assertions.assertEquals(Set.of(0L, 1L),
					Set.of(JmsMessageHelper.getLongProperty(firstDelivery, ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_COUNT_PARAMETER, 0L),
							JmsMessageHelper.getLongProperty(secondDelivery, ExtendedMessagingMessageListenerAdapter.RETRY_IN_RESCHEDULE_COUNT_PARAMETER, 0L)));
			Assertions.assertNull(consumer.receive(TestHelper.REGULAR_WAIT));
		}
		this.assertQueueEmptyAndNotDeadLettered(queue);
	}

}
