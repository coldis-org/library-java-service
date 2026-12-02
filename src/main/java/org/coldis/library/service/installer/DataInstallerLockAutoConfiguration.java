package org.coldis.library.service.installer;

import org.coldis.library.persistence.lock.LockServiceComponent;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Registers the persistence data installer lock when the persistence lock service is available (without it,
 * data sets are installed without a lock).
 */
@AutoConfiguration
@ConditionalOnClass(name = "org.coldis.library.persistence.lock.LockServiceComponent")
@ConditionalOnBean(type = "org.coldis.library.persistence.lock.LockServiceComponent")
public class DataInstallerLockAutoConfiguration {

	/**
	 * Data installer lock.
	 *
	 * @param  lockService Lock service.
	 * @return             The data installer lock.
	 */
	@Bean
	@ConditionalOnMissingBean
	public DataInstallerLock dataInstallerLock(
			final LockServiceComponent lockService) {
		return new PersistenceDataInstallerLock(lockService);
	}

}
