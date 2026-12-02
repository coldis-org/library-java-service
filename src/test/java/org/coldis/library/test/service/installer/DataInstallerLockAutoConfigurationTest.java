package org.coldis.library.test.service.installer;

import org.coldis.library.service.installer.DataInstallerLock;
import org.coldis.library.service.installer.DataInstallerLockAutoConfiguration;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Data installer lock auto-configuration test without the persistence lock service (an isolated context, not the
 * shared test context; with the lock service, see DataInstallerTest#testLockAutoConfigured).
 */
public class DataInstallerLockAutoConfigurationTest {

	/**
	 * Context runner with the lock auto-configuration only.
	 */
	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(DataInstallerLockAutoConfiguration.class));

	/**
	 * Without the persistence lock service, no lock is registered (data sets are installed without a lock).
	 */
	@Test
	@DisplayName("Without the persistence lock service, no data installer lock")
	public void testNoLockWithoutLockService() {
		this.contextRunner.run(context -> Assertions.assertTrue(context.getBeansOfType(DataInstallerLock.class).isEmpty()));
	}

}
