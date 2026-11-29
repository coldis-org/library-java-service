package org.coldis.library.service.throttle;

import org.coldis.library.cache.Throttle;
import org.coldis.library.service.jms.ArtemisJmsTemplateHelper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * JMS send throttle synchronized across instances: the
 * {@value ArtemisJmsTemplateHelper#SYNCHRONIZED_SEND_THROTTLE_BEAN} bean is
 * the {@link SynchronizedThrottle} named {@value #THROTTLE_NAME}, so the sends
 * of messages that ask for it ({@code JmsMessage.throttleSynchronized}, or the
 * {@code org.coldis.library.service.jms.send-throttle.synchronized} default)
 * are throttled across the instances that share the throttle's table.
 *
 * Inherits the synchronized throttle's guarantees and limits: another instance
 * learns of a send within about one synchronization interval, it keeps
 * throttling locally when the database is unavailable, and a release after the
 * run was pushed is local only. So it reduces repeated sends of a key across
 * instances; it does not make them impossible. Only for the triggers the send
 * throttle is meant for (a later trigger follows, the consumer re-reads current
 * state).
 */
@Configuration
@ConditionalOnProperty(
		name = SynchronizedThrottleProperties.ENABLED_PROPERTY,
		havingValue = "true",
		matchIfMissing = true
)
public class SynchronizedJmsSendThrottleConfiguration {

	/**
	 * Throttle name of the JMS sends.
	 */
	public static final String THROTTLE_NAME = "jms-send";

	/**
	 * Creates the synchronized JMS send throttle.
	 *
	 * @param  synchronizedThrottle Synchronized throttle.
	 * @return                      The JMS send throttle.
	 */
	@Bean(name = ArtemisJmsTemplateHelper.SYNCHRONIZED_SEND_THROTTLE_BEAN)
	public Throttle jmsSynchronizedSendThrottle(
			final SynchronizedThrottle synchronizedThrottle) {
		return synchronizedThrottle.named(SynchronizedJmsSendThrottleConfiguration.THROTTLE_NAME);
	}

}
