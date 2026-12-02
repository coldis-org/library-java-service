package org.coldis.library.test.service.installer;

import org.coldis.library.persistence.lock.LockServiceComponent;
import org.coldis.library.service.installer.DataInstallerLock;
import org.coldis.library.service.installer.PersistenceDataInstallerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Data installer lock for tests (replaces the auto-configured one, wrapping the same persistence lock).
 */
@Configuration
public class DataInstallerTestLockConfiguration {

	/**
	 * Data installer lock.
	 *
	 * @param  lockService     Lock service.
	 * @param  applicationName Application name.
	 * @return                 The lock.
	 */
	@Bean
	public DataInstallerLock dataInstallerLock(
			final LockServiceComponent lockService,
			@Value("${spring.application.name:}")
			final String applicationName) {
		return new DataInstallerTestLock(new PersistenceDataInstallerLock(lockService, applicationName));
	}

}
