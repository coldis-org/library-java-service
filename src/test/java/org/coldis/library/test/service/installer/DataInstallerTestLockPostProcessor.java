package org.coldis.library.test.service.installer;

import org.coldis.library.service.installer.DataInstallerLock;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

/**
 * Wraps the auto-configured data installer lock in a {@link DataInstallerTestLock} (so the tests go through the
 * production auto-configuration, and can still make the lock fail).
 */
@Component
public class DataInstallerTestLockPostProcessor implements BeanPostProcessor {

	/**
	 * @see BeanPostProcessor#postProcessAfterInitialization(Object, String)
	 */
	@Override
	public Object postProcessAfterInitialization(
			final Object bean,
			final String beanName) {
		return ((bean instanceof DataInstallerLock) && !(bean instanceof DataInstallerTestLock)) ? new DataInstallerTestLock((DataInstallerLock) bean)
				: bean;
	}

}
