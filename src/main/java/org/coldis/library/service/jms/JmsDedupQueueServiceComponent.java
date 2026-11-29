package org.coldis.library.service.jms;

import java.time.Duration;
import java.util.List;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.jms.support.converter.MessageConverter;
import org.springframework.stereotype.Component;

import jakarta.jms.JMSException;
import jakarta.jms.Message;

/**
 * Manual drain for a lagged trigger queue on Artemis (it relies on the origin
 * Artemis stamps on moved messages; off unless
 * {@value #ENABLED_PROPERTY} is true): messages moved by hand into the dedup
 * queue ({@code org.coldis.library.service.jms.dedup-queue.queue}, the Artemis
 * console's "move messages") go back to the queue they came from, once per key
 * and spread over time.
 *
 * Artemis stamps each moved message with its origin
 * ({@value #ORIGIN_ADDRESS_PROPERTY}). The listener reads it, the message's
 * stale-filter key and its payload, and re-posts the payload to the origin
 * through the regular sender:
 * <ul>
 * <li>with its key (the stale-filter key, or else the last-value key; none
 * means no dedup), namespaced by {@value #THROTTLE_KEY_PREFIX}, as the send
 * throttle key, for
 * {@code throttle-interval}: later copies of the same key to the same origin
 * are dropped at send (the dedup). The throttle is synchronized across
 * instances ({@link JmsMessage#getThrottleSynchronized()}) unless
 * {@code synchronized} is false;</li>
 * <li>with a random delay of up to {@code spread}: the survivors reach the
 * origin spread over the window, not as one burst;</li>
 * <li>keeping the stale-filter key, so the origin's own filter still
 * applies.</li>
 * </ul>
 *
 * Only for trigger messages whose consumer re-reads current state: a dropped
 * copy is never replayed. In a real drain the moved copies are old, so the
 * stale filter on this listener usually drops the later copies of a key before
 * they reach the throttle (once the first copy's key was processed); the
 * throttle catches the rest. Dropped copies are counted by the stale filter's
 * dropped-message metric or the send throttle's skipped-sends metric. The re-post carries the payload, the stale-filter
 * key and the last-value key only: other properties of the original message
 * (custom properties, priority) are not copied, so an origin whose
 * consumer or selector depends on them should not be drained here. Messages
 * with neither key go back spread but not deduplicated.
 *
 * Origins are restricted: a message is only re-posted to an address starting
 * with one of {@code allowed-origins} (none by default, so nothing goes back
 * until a service lists its queues; end each prefix with a separator, such as
 * {@code loan/}, so it cannot match a longer name), never to the dedup queue
 * itself. A message
 * without an origin (not moved there by Artemis) or with an origin outside the
 * list fails before its payload is read, and follows the broker's redelivery
 * and dead-letter policy.
 *
 * The listener consumes the queue on one broker: its container factory
 * ({@code container-factory}) and the template it re-posts with
 * ({@code jms-template}) must be of the same broker. A service with more
 * brokers adds a listener per broker calling
 * {@link #repost(Message, JmsTemplate)} with that broker's template.
 */
@Component
@ConditionalOnProperty(
		name = JmsDedupQueueServiceComponent.ENABLED_PROPERTY,
		havingValue = "true"
)
public class JmsDedupQueueServiceComponent {

	/**
	 * Logger.
	 */
	private static final Logger LOGGER = LoggerFactory.getLogger(JmsDedupQueueServiceComponent.class);

	/**
	 * Properties prefix.
	 */
	public static final String PROPERTIES_PREFIX = "org.coldis.library.service.jms.dedup-queue";

	/**
	 * Enabled property (off by default).
	 */
	public static final String ENABLED_PROPERTY = JmsDedupQueueServiceComponent.PROPERTIES_PREFIX + ".enabled";

	/**
	 * Property Artemis sets on a moved message with the address it was moved
	 * from.
	 */
	public static final String ORIGIN_ADDRESS_PROPERTY = "_AMQ_ORIG_ADDRESS";

	/**
	 * Property of the Artemis last-value key (used as the dedup key when there is
	 * no stale-filter key).
	 */
	public static final String LAST_VALUE_KEY_PROPERTY = "_AMQ_LVQ_NAME";

	/**
	 * Namespace of the drain's send throttle keys, so they never collide with a
	 * producer throttling the same destination by the same key (whose own
	 * interval would otherwise be overridden by the drain's).
	 */
	public static final String THROTTLE_KEY_PREFIX = "dedup-queue:";

	/**
	 * How long a key re-posted to an origin drops its later copies. It should
	 * cover the time a moved chunk takes to drain through the dedup queue. Each
	 * key held costs memory on every instance until the interval passes, so drain
	 * a large backlog in chunks rather than raising it far.
	 */
	@Value("${" + JmsDedupQueueServiceComponent.PROPERTIES_PREFIX + ".throttle-interval:PT2H}")
	private Duration throttleInterval;

	/**
	 * Maximum random delay of each re-post: the window the survivors are spread
	 * over.
	 */
	@Value("${" + JmsDedupQueueServiceComponent.PROPERTIES_PREFIX + ".spread:PT1H}")
	private Duration spread;

	/**
	 * If the dedup is synchronized across instances (the synchronized send
	 * throttle; local per instance otherwise, or when there is none).
	 */
	@Value("${" + JmsDedupQueueServiceComponent.PROPERTIES_PREFIX + ".synchronized:true}")
	private boolean throttleSynchronized;

	/**
	 * Dedup queue (never an allowed origin).
	 */
	@Value("${" + JmsDedupQueueServiceComponent.PROPERTIES_PREFIX + ".queue:dedup}")
	private String dedupQueue;

	/**
	 * Address prefixes messages may be re-posted to (comma separated; none by
	 * default).
	 */
	@Value("${" + JmsDedupQueueServiceComponent.PROPERTIES_PREFIX + ".allowed-origins:}")
	private List<String> allowedOrigins;

	/**
	 * Name of the JMS template the listener re-posts with (of the same broker as
	 * its container factory).
	 */
	@Value("${" + JmsDedupQueueServiceComponent.PROPERTIES_PREFIX + ".jms-template:jmsTemplate}")
	private String jmsTemplateName;

	/**
	 * Bean factory (resolves the re-post template by name).
	 */
	@Autowired
	private BeanFactory beanFactory;

	/**
	 * JMS template the listener re-posts with, resolved at startup (a wrong
	 * {@code jms-template} name fails the startup, not the first drained
	 * message).
	 */
	private JmsTemplate jmsTemplate;

	/**
	 * Converter the listeners use, to read the moved payload back as its own
	 * type.
	 */
	@Autowired
	@Qualifier("enhancedJmsMessageConverter")
	private MessageConverter messageConverter;

	/**
	 * JMS template helper (applies the send throttle).
	 */
	@Autowired
	private JmsTemplateHelper jmsTemplateHelper;

	/**
	 * Resolves the listener's re-post template.
	 */
	@PostConstruct
	public void resolveJmsTemplate() {
		this.jmsTemplate = this.beanFactory.getBean(this.jmsTemplateName, JmsTemplate.class);
	}

	/**
	 * The re-post of a moved message: its payload to its origin, spread over the
	 * window, and deduplicated by its key: the stale-filter key, or else the
	 * last-value key. A message with neither is re-posted without dedup. Both keys
	 * are kept on the re-post, so the origin's stale filter and last-value
	 * semantics still apply. Part of the supported API, for services that re-post
	 * through their own listeners.
	 *
	 * @param  origin               Address the message was moved from.
	 * @param  payload              Message payload.
	 * @param  staleFilterKey       Stale-filter key, or null.
	 * @param  lastValueKey         Last-value key, or null.
	 * @param  throttleInterval     How long a key drops its later copies.
	 * @param  spread               Maximum random delay.
	 * @param  throttleSynchronized If the dedup is synchronized across instances.
	 * @return                      The message to send.
	 */
	public static JmsMessage<Object> buildRepost(
			final String origin,
			final Object payload,
			final String staleFilterKey,
			final String lastValueKey,
			final Duration throttleInterval,
			final Duration spread,
			final boolean throttleSynchronized) {
		final JmsMessage<Object> repost = new JmsMessage<>().withDestination(origin).withMessage(payload).withStaleFilterKey(staleFilterKey)
				.withLastValueKey(lastValueKey).withRandomDelay(spread);
		final String dedupKey = (staleFilterKey != null ? staleFilterKey : lastValueKey);
		if (dedupKey != null) {
			repost.withThrottleKey(JmsDedupQueueServiceComponent.THROTTLE_KEY_PREFIX + dedupKey).withThrottleInterval(throttleInterval)
					.withThrottleSynchronized(throttleSynchronized);
		}
		return repost;
	}

	/**
	 * If messages may be re-posted to the origin: it starts with an allowed
	 * prefix and is not the dedup queue itself.
	 *
	 * @param  origin Origin address (null when missing).
	 * @return        If the origin is allowed.
	 */
	private boolean isAllowedOrigin(
			final String origin) {
		return (origin != null) && !origin.equals(this.dedupQueue) && (this.allowedOrigins != null)
				&& this.allowedOrigins.stream().map(String::trim).anyMatch(prefix -> !prefix.isEmpty() && origin.startsWith(prefix));
	}

	/**
	 * Re-posts one moved message to its origin, through the template of the
	 * broker it was moved on.
	 *
	 * @param  message      Moved message.
	 * @param  template     Template of the broker the message is on.
	 * @throws JMSException If the message cannot be read.
	 */
	public void repost(
			final Message message,
			final JmsTemplate template) throws JMSException {
		final String origin = message.getStringProperty(JmsDedupQueueServiceComponent.ORIGIN_ADDRESS_PROPERTY);
		if (!this.isAllowedOrigin(origin)) {
			throw new IllegalStateException("Message " + message.getJMSMessageID() + " has no allowed " + JmsDedupQueueServiceComponent.ORIGIN_ADDRESS_PROPERTY
					+ " (" + origin + "): only messages moved by Artemis from an allowed origin can be routed back.");
		}
		final String staleFilterKey = (message.propertyExists(JmsMessage.STALE_FILTER_KEY_PROPERTY)
				? message.getStringProperty(JmsMessage.STALE_FILTER_KEY_PROPERTY)
				: null);
		final String lastValueKey = (message.propertyExists(JmsDedupQueueServiceComponent.LAST_VALUE_KEY_PROPERTY)
				? message.getStringProperty(JmsDedupQueueServiceComponent.LAST_VALUE_KEY_PROPERTY)
				: null);
		this.jmsTemplateHelper.send(template, JmsDedupQueueServiceComponent.buildRepost(origin, this.messageConverter.fromMessage(message), staleFilterKey,
				lastValueKey, this.throttleInterval, this.spread, this.throttleSynchronized));
		JmsDedupQueueServiceComponent.LOGGER.debug("Re-posted (unless throttled) a moved message to {} with keys {} / {}.", origin, staleFilterKey,
				lastValueKey);
	}

	/**
	 * Dedup queue listener. Deliberately without a Spring transaction (a library
	 * listener cannot assume the service has a transaction manager): the re-post
	 * is at most once. If the listener's session rolls back after the send, the
	 * key stays held and the redelivered copy is dropped as a duplicate, which is
	 * acceptable for the triggers this queue is for (their consumer re-reads
	 * current state, and a later trigger follows).
	 *
	 * @param  message      Moved message.
	 * @throws JMSException If the message cannot be read.
	 */
	@JmsListener(
			destination = "${" + JmsDedupQueueServiceComponent.PROPERTIES_PREFIX + ".queue:dedup}",
			containerFactory = "${" + JmsDedupQueueServiceComponent.PROPERTIES_PREFIX + ".container-factory:jmsListenerContainerFactory}",
			concurrency = "${" + JmsDedupQueueServiceComponent.PROPERTIES_PREFIX + ".concurrency:1}"
	)
	public void dedupAsync(
			final Message message) throws JMSException {
		this.repost(message, this.jmsTemplate);
	}

}
