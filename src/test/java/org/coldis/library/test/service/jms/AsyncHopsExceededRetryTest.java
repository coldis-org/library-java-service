package org.coldis.library.test.service.jms;

import java.util.Collections;
import java.util.Enumeration;
import java.util.function.Supplier;

import org.apache.activemq.artemis.api.core.management.ResourceNames;
import org.apache.activemq.artemis.api.jms.management.JMSManagementHelper;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.coldis.library.helper.RandomHelper;
import org.coldis.library.service.jms.ExtendedMessagingMessageListenerAdapter;
import org.coldis.library.service.jms.JmsConverterProperties;
import org.coldis.library.test.StartTestWithContainerExtension;
import org.coldis.library.test.TestHelper;
import org.coldis.library.test.TestWithContainer;
import org.coldis.library.test.service.ContainerTestHelper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.jms.ConnectionFactoryUnwrapper;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jms.core.JmsTemplate;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.Message;
import jakarta.jms.MessageConsumer;
import jakarta.jms.QueueBrowser;
import jakarta.jms.QueueConnection;
import jakarta.jms.QueueRequestor;
import jakarta.jms.QueueSession;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;

/**
 * Broker retry (the Artemis console "Retry", i.e. the queue control retry
 * operation) of messages sent to the async hops exceeded queue. Listeners are
 * in {@link AsyncHopsExceededRetryTestListener}.
 */
@TestWithContainer(reuse = true, stopDelay = ContainerTestHelper.CONTAINER_STOP_DELAY_SECONDS)
@ExtendWith(StartTestWithContainerExtension.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@DisplayName("Async hops exceeded queue — broker retry")
public class AsyncHopsExceededRetryTest extends ContainerTestHelper {

	/** Async hops exceeded queue. */
	private static final String EXCEEDED_QUEUE = "async-hops/exceeded";

	/** Test message identifier property. */
	private static final String TEST_IDENTIFIER_PROPERTY = "retryTestIdentifier";

	/** Connection factory. */
	@Autowired
	private ConnectionFactory connectionFactory;

	/** JMS template. */
	@Autowired
	private JmsTemplate jmsTemplate;

	/** JMS topic template. */
	@Autowired
	@Qualifier("jmsTopicTemplate")
	private JmsTemplate jmsTopicTemplate;

	/** JMS converter properties. */
	@Autowired
	private JmsConverterProperties jmsConverterProperties;

	/** Meter registry. */
	@Autowired
	private MeterRegistry meterRegistry;

	/**
	 * Gets the native connection factory.
	 *
	 * @return Native connection factory.
	 */
	private ActiveMQConnectionFactory getNativeConnectionFactory() {
		return (ActiveMQConnectionFactory) ConnectionFactoryUnwrapper.unwrap(this.connectionFactory);
	}

	/**
	 * Counts the test messages in the exceeded queue.
	 *
	 * @param  testIdentifier Test identifier.
	 * @return                Number of test messages in the exceeded queue.
	 */
	private Integer countInExceededQueue(
			final Long testIdentifier) {
		try (QueueConnection connection = this.getNativeConnectionFactory().createQueueConnection();
				QueueSession session = connection.createQueueSession(false, Session.AUTO_ACKNOWLEDGE);
				QueueBrowser browser = session.createBrowser(session.createQueue(AsyncHopsExceededRetryTest.EXCEEDED_QUEUE),
						AsyncHopsExceededRetryTest.TEST_IDENTIFIER_PROPERTY + " = " + testIdentifier)) {
			connection.start();
			@SuppressWarnings("unchecked")
			final Enumeration<Message> messages = browser.getEnumeration();
			return Collections.list(messages).size();
		}
		catch (final Exception exception) {
			throw new IllegalStateException(exception);
		}
	}

	/**
	 * Takes (consumes) the test message from the exceeded queue.
	 *
	 * @param  testIdentifier Test identifier.
	 * @return                The taken message, or null when there is none.
	 */
	private Message takeFromExceededQueue(
			final Long testIdentifier) throws Exception {
		try (QueueConnection connection = this.getNativeConnectionFactory().createQueueConnection();
				QueueSession session = connection.createQueueSession(false, Session.AUTO_ACKNOWLEDGE);
				MessageConsumer consumer = session.createConsumer(session.createQueue(AsyncHopsExceededRetryTest.EXCEEDED_QUEUE),
						AsyncHopsExceededRetryTest.TEST_IDENTIFIER_PROPERTY + " = " + testIdentifier)) {
			connection.start();
			return consumer.receive(TestHelper.REGULAR_WAIT);
		}
	}

	/**
	 * Invokes the broker retry operation on the exceeded queue (what the console
	 * "Retry" does) for the test messages.
	 *
	 * @param  testIdentifier Test identifier.
	 * @return                Number of retried messages.
	 */
	private Integer retryExceededQueue(
			final Long testIdentifier) throws Exception {
		try (QueueConnection connection = this.getNativeConnectionFactory().createQueueConnection();
				QueueSession session = connection.createQueueSession(false, Session.AUTO_ACKNOWLEDGE)) {
			final QueueRequestor requestor = new QueueRequestor(session, session.createQueue("activemq.management"));
			connection.start();
			final Message request = session.createMessage();
			JMSManagementHelper.putOperationInvocation(request, ResourceNames.QUEUE + AsyncHopsExceededRetryTest.EXCEEDED_QUEUE, "retryMessages",
					AsyncHopsExceededRetryTest.TEST_IDENTIFIER_PROPERTY + " = " + testIdentifier);
			final Message reply = requestor.request(request);
			Assertions.assertTrue(JMSManagementHelper.hasOperationSucceeded(reply));
			return ((Number) JMSManagementHelper.getResult(reply)).intValue();
		}
	}

	/**
	 * Waits until a count reaches the expected value, then checks it does not go
	 * past it (late duplicates or fan-out).
	 *
	 * @param count         Count supplier.
	 * @param expectedCount Expected count.
	 */
	private void assertCountSettles(
			final Supplier<Long> count,
			final Long expectedCount) throws Exception {
		TestHelper.waitUntilValid(count, actualCount -> actualCount >= expectedCount, TestHelper.REGULAR_WAIT, TestHelper.SHORT_WAIT);
		Assertions.assertEquals(expectedCount, count.get());
		Assertions.assertFalse(TestHelper.waitUntilValid(count, actualCount -> actualCount > expectedCount, TestHelper.REGULAR_WAIT, TestHelper.SHORT_WAIT));
	}

	/**
	 * Gets the async hops summary of the original queue.
	 *
	 * @return The summary, or null when nothing was recorded yet.
	 */
	private DistributionSummary getAsyncHopsSummary() {
		return this.meterRegistry.find(ExtendedMessagingMessageListenerAdapter.ASYNC_HOPS_METRIC)
				.tag("destination", AsyncHopsExceededRetryTestListener.ORIGINAL_QUEUE).summary();
	}

	/**
	 * Gets the async hops summary count of the original queue.
	 *
	 * @return The recorded messages count.
	 */
	private Long getAsyncHopsCount() {
		final DistributionSummary asyncHopsSummary = this.getAsyncHopsSummary();
		return (asyncHopsSummary == null ? 0L : asyncHopsSummary.count());
	}

	/**
	 * Gets the async hops summary total of the original queue.
	 *
	 * @return The sum of the recorded hops.
	 */
	private Double getAsyncHopsTotal() {
		final DistributionSummary asyncHopsSummary = this.getAsyncHopsSummary();
		return (asyncHopsSummary == null ? 0D : asyncHopsSummary.totalAmount());
	}

	/**
	 * Gets the async hops exceeded count of the original queue.
	 *
	 * @return The exceeded messages count.
	 */
	private Long getAsyncHopsExceededCount() {
		final Counter exceededCounter = this.meterRegistry.find(ExtendedMessagingMessageListenerAdapter.ASYNC_HOPS_EXCEEDED_METRIC)
				.tag("destination", AsyncHopsExceededRetryTestListener.ORIGINAL_QUEUE).counter();
		return (exceededCounter == null ? 0L : (long) exceededCounter.count());
	}

	/**
	 * Sends a test message to the original queue with a given async hop.
	 *
	 * @param testIdentifier Test identifier.
	 * @param asyncHop       Async hop (null for a null-valued hop property, read
	 *                           as absent).
	 */
	private void sendWithAsyncHop(
			final Long testIdentifier,
			final Long asyncHop) {
		this.jmsTemplate.convertAndSend(AsyncHopsExceededRetryTestListener.ORIGINAL_QUEUE,
				new DtoTestObject(testIdentifier, "2", "3", 4, new int[] { 5, 6 }, 7), message -> {
					message.setObjectProperty(ExtendedMessagingMessageListenerAdapter.CURRENT_ASYNC_HOP_PARAMETER, asyncHop);
					message.setLongProperty(AsyncHopsExceededRetryTest.TEST_IDENTIFIER_PROPERTY, testIdentifier);
					return message;
				});
	}

	/**
	 * Sends a message already over the hops limit, waits for it in the exceeded
	 * queue and retries it.
	 *
	 * @param template            Template to send with.
	 * @param destination         Destination.
	 * @param expectedCopiesCount Expected copies in the exceeded queue (one per
	 *                                consuming queue).
	 */
	private void sendExceededAndRetry(
			final JmsTemplate template,
			final String destination,
			final Integer expectedCopiesCount) throws Exception {
		final Long testIdentifier = RandomHelper.getPositiveRandomLong(Long.MAX_VALUE);
		AsyncHopsExceededRetryTestListener.reset(testIdentifier);
		final Long exceededHop = this.jmsConverterProperties.getMaximumAsyncHops() + 1;

		// Sends a message already over the hops limit, and waits for it in the
		// exceeded queue.
		template.convertAndSend(destination, new DtoTestObject(testIdentifier, "2", "3", 4, new int[] { 5, 6 }, 7), message -> {
			message.setLongProperty(ExtendedMessagingMessageListenerAdapter.CURRENT_ASYNC_HOP_PARAMETER, exceededHop);
			message.setLongProperty(AsyncHopsExceededRetryTest.TEST_IDENTIFIER_PROPERTY, testIdentifier);
			return message;
		});
		TestHelper.waitUntilValid(() -> this.countInExceededQueue(testIdentifier), count -> count >= expectedCopiesCount, TestHelper.REGULAR_WAIT,
				TestHelper.SHORT_WAIT);
		Assertions.assertEquals(expectedCopiesCount, this.countInExceededQueue(testIdentifier));
		Assertions.assertEquals(0L, AsyncHopsExceededRetryTestListener.getTotalProcessedCount());

		// Retries it as the console does.
		Assertions.assertEquals(expectedCopiesCount, this.retryExceededQueue(testIdentifier));
		TestHelper.waitUntilValid(() -> this.countInExceededQueue(testIdentifier), count -> count == 0, TestHelper.REGULAR_WAIT, TestHelper.SHORT_WAIT);
		Assertions.assertEquals(0, this.countInExceededQueue(testIdentifier));
	}

	/**
	 * Tests the async hops metrics: every received message records its hop, and
	 * only messages moved to the exceeded queue are counted as exceeded.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Received messages record their async hop and moved ones count as exceeded, by destination")
	public void testAsyncHopsMetrics() throws Exception {
		final Long testIdentifier = RandomHelper.getPositiveRandomLong(Long.MAX_VALUE);
		AsyncHopsExceededRetryTestListener.reset(testIdentifier);
		final Long maximumAsyncHops = this.jmsConverterProperties.getMaximumAsyncHops();
		final Long asyncHopsCountBefore = this.getAsyncHopsCount();
		final Double asyncHopsTotalBefore = this.getAsyncHopsTotal();
		final Long asyncHopsExceededCountBefore = this.getAsyncHopsExceededCount();

		// Sends two messages over the limit, one under it and one without a hop.
		this.sendWithAsyncHop(testIdentifier, maximumAsyncHops + 1);
		this.sendWithAsyncHop(testIdentifier, maximumAsyncHops + 2);
		this.sendWithAsyncHop(testIdentifier, 3L);
		this.sendWithAsyncHop(testIdentifier, null);

		// Only the messages over the limit are moved and counted as exceeded, all
		// four record their hop (0 for the one without a hop).
		this.assertCountSettles(() -> AsyncHopsExceededRetryTestListener.getProcessedCount(AsyncHopsExceededRetryTestListener.QUEUE_LISTENER), 2L);
		this.assertCountSettles(this::getAsyncHopsExceededCount, asyncHopsExceededCountBefore + 2);
		this.assertCountSettles(this::getAsyncHopsCount, asyncHopsCountBefore + 4);
		Assertions.assertEquals(2, this.countInExceededQueue(testIdentifier));
		Assertions.assertEquals(asyncHopsTotalBefore + (maximumAsyncHops + 1) + (maximumAsyncHops + 2) + 3, this.getAsyncHopsTotal());
		Assertions.assertTrue(this.getAsyncHopsSummary().max() >= (maximumAsyncHops + 2));

		// Cleans the exceeded queue up.
		Assertions.assertNotNull(this.takeFromExceededQueue(testIdentifier));
		Assertions.assertNotNull(this.takeFromExceededQueue(testIdentifier));
		Assertions.assertEquals(0, this.countInExceededQueue(testIdentifier));
	}

	/**
	 * Tests retrying a queue message from the exceeded queue.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Retrying an exceeded queue message returns it to its queue, processed once")
	public void testRetryQueueMessageFromExceededQueue() throws Exception {
		this.sendExceededAndRetry(this.jmsTemplate, AsyncHopsExceededRetryTestListener.ORIGINAL_QUEUE, 1);
		this.assertCountSettles(() -> AsyncHopsExceededRetryTestListener.getProcessedCount(AsyncHopsExceededRetryTestListener.QUEUE_LISTENER), 1L);
	}

	/**
	 * Tests that a message with a null-valued hop property (as copied to the
	 * exceeded queue by previous versions) is processed.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("A message with a null async hop (copied by previous versions) is processed once")
	public void testNullAsyncHopMessageIsProcessed() throws Exception {
		final Long testIdentifier = RandomHelper.getPositiveRandomLong(Long.MAX_VALUE);
		AsyncHopsExceededRetryTestListener.reset(testIdentifier);
		this.jmsTemplate.convertAndSend(AsyncHopsExceededRetryTestListener.ORIGINAL_QUEUE,
				new DtoTestObject(testIdentifier, "2", "3", 4, new int[] { 5, 6 }, 7), message -> {
					message.setObjectProperty(ExtendedMessagingMessageListenerAdapter.CURRENT_ASYNC_HOP_PARAMETER, null);
					return message;
				});
		this.assertCountSettles(() -> AsyncHopsExceededRetryTestListener.getProcessedCount(AsyncHopsExceededRetryTestListener.QUEUE_LISTENER), 1L);
	}

	/**
	 * Tests that a text payload with format characters reaches the exceeded queue
	 * (the exception text used to be formatted over the payload, and a '%' threw,
	 * rolling the copy back), and that an inherited original queue is overwritten
	 * with the consumed queue.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("An exceeded text message with '%' and a stale original queue reaches the exceeded queue, re-pointed")
	public void testFormatCharactersAndStaleOriginalQueue() throws Exception {
		final Long testIdentifier = RandomHelper.getPositiveRandomLong(Long.MAX_VALUE);
		AsyncHopsExceededRetryTestListener.reset(testIdentifier);
		final Long exceededHop = this.jmsConverterProperties.getMaximumAsyncHops() + 1;
		this.jmsTemplate.convertAndSend(AsyncHopsExceededRetryTestListener.ORIGINAL_QUEUE, "100% sure: %s %d %n", message -> {
			message.setLongProperty(ExtendedMessagingMessageListenerAdapter.CURRENT_ASYNC_HOP_PARAMETER, exceededHop);
			message.setLongProperty(AsyncHopsExceededRetryTest.TEST_IDENTIFIER_PROPERTY, testIdentifier);
			message.setStringProperty(org.apache.activemq.artemis.api.core.Message.HDR_ORIGINAL_QUEUE.toString(), "stale/original/queue");
			return message;
		});
		TestHelper.waitUntilValid(() -> this.countInExceededQueue(testIdentifier), count -> count >= 1, TestHelper.REGULAR_WAIT, TestHelper.SHORT_WAIT);
		final Message exceededMessage = this.takeFromExceededQueue(testIdentifier);
		Assertions.assertNotNull(exceededMessage);
		Assertions.assertEquals("100% sure: %s %d %n", ((TextMessage) exceededMessage).getText());
		Assertions.assertEquals(AsyncHopsExceededRetryTestListener.ORIGINAL_QUEUE,
				exceededMessage.getStringProperty(org.apache.activemq.artemis.api.core.Message.HDR_ORIGINAL_QUEUE.toString()));
		Assertions.assertEquals(0L, exceededMessage.getLongProperty(ExtendedMessagingMessageListenerAdapter.CURRENT_ASYNC_HOP_PARAMETER));
	}

	/**
	 * Tests that an exceeded message of a non-durable, non-shared subscription
	 * (temporary queue) gets no original queue, even when it inherited one, so the
	 * broker skips its retry instead of following the inherited value.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("An exceeded non-durable subscription message gets no original queue and is not retried")
	public void testNonDurableSubscriptionHasNoOriginalQueue() throws Exception {
		final Long testIdentifier = RandomHelper.getPositiveRandomLong(Long.MAX_VALUE);
		AsyncHopsExceededRetryTestListener.reset(testIdentifier);
		final Long exceededHop = this.jmsConverterProperties.getMaximumAsyncHops() + 1;
		this.jmsTopicTemplate.convertAndSend(AsyncHopsExceededRetryTestListener.NON_DURABLE_TOPIC,
				new DtoTestObject(testIdentifier, "2", "3", 4, new int[] { 5, 6 }, 7), message -> {
					message.setLongProperty(ExtendedMessagingMessageListenerAdapter.CURRENT_ASYNC_HOP_PARAMETER, exceededHop);
					message.setLongProperty(AsyncHopsExceededRetryTest.TEST_IDENTIFIER_PROPERTY, testIdentifier);
					message.setStringProperty(org.apache.activemq.artemis.api.core.Message.HDR_ORIGINAL_QUEUE.toString(),
							AsyncHopsExceededRetryTestListener.ORIGINAL_QUEUE);
					return message;
				});
		TestHelper.waitUntilValid(() -> this.countInExceededQueue(testIdentifier), count -> count >= 1, TestHelper.REGULAR_WAIT, TestHelper.SHORT_WAIT);
		Assertions.assertEquals(1, this.countInExceededQueue(testIdentifier));
		// The retry operation counts matching messages, not moved ones: the message
		// must stay.
		this.retryExceededQueue(testIdentifier);
		Assertions.assertFalse(TestHelper.waitUntilValid(() -> this.countInExceededQueue(testIdentifier), count -> count == 0, TestHelper.REGULAR_WAIT,
				TestHelper.SHORT_WAIT));
		final Message exceededMessage = this.takeFromExceededQueue(testIdentifier);
		Assertions.assertNotNull(exceededMessage);
		Assertions.assertNull(exceededMessage.getStringProperty(org.apache.activemq.artemis.api.core.Message.HDR_ORIGINAL_QUEUE.toString()));
		Assertions.assertEquals(0L, AsyncHopsExceededRetryTestListener.getTotalProcessedCount());
	}

	/**
	 * Tests retrying topic messages from the exceeded queue: each copy goes back
	 * only to the subscription it came from.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Retrying exceeded topic messages returns each to its own subscription only")
	public void testRetryTopicMessageFromExceededQueue() throws Exception {
		this.sendExceededAndRetry(this.jmsTopicTemplate, AsyncHopsExceededRetryTestListener.ORIGINAL_TOPIC, 2);
		this.assertCountSettles(AsyncHopsExceededRetryTestListener::getTotalProcessedCount, 2L);
		Assertions.assertEquals(1L, AsyncHopsExceededRetryTestListener.getProcessedCount(AsyncHopsExceededRetryTestListener.FIRST_SUBSCRIPTION_LISTENER));
		Assertions.assertEquals(1L, AsyncHopsExceededRetryTestListener.getProcessedCount(AsyncHopsExceededRetryTestListener.SECOND_SUBSCRIPTION_LISTENER));
	}

}
