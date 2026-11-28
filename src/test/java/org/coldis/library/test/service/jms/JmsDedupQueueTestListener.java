package org.coldis.library.test.service.jms;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.jms.annotation.JmsListener;
import org.springframework.stereotype.Component;

/**
 * Origin queue of {@link JmsDedupQueueIntegrationTest}: records what the dedup
 * queue re-posts to it. A bean so it is registered once in the shared context.
 */
@Component
public class JmsDedupQueueTestListener {

	/**
	 * Origin queue.
	 */
	public static final String ORIGIN_QUEUE = "dedup/test/origin";

	/**
	 * Received messages.
	 */
	private static final List<String> RECEIVED_MESSAGES = new CopyOnWriteArrayList<>();

	/**
	 * Gets the received messages.
	 *
	 * @return The received messages.
	 */
	public static List<String> getReceivedMessages() {
		return JmsDedupQueueTestListener.RECEIVED_MESSAGES;
	}

	/**
	 * Records a re-posted message.
	 *
	 * @param message Message.
	 */
	@JmsListener(destination = JmsDedupQueueTestListener.ORIGIN_QUEUE)
	public void receive(
			final String message) {
		JmsDedupQueueTestListener.RECEIVED_MESSAGES.add(message);
	}

}
