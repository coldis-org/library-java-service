package org.coldis.library.service.installer;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.coldis.library.exception.BusinessException;
import org.coldis.library.persistence.LockBehavior;
import org.coldis.library.persistence.lock.LockServiceComponent;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Data installer lock on the persistence lock service: a database advisory lock per data set, held by a
 * transaction of its own for the whole installation of the data set. That transaction has its own timeout
 * (<code>org.coldis.configuration.data-installer-lock-timeout</code>, seconds; one hour by default), not the
 * default transaction timeout, which is far shorter than installing a large data set takes (and the REST calls
 * made inside it stop at its deadline). Registered by
 * {@link DataInstallerLockAutoConfiguration} only when the persistence lock service is available.
 */
public class PersistenceDataInstallerLock implements DataInstallerLock {

	/**
	 * Lock namespace of the data installer.
	 */
	public static final String LOCK_NAMESPACE = "org.coldis.library.service.installer";

	/**
	 * Lock service.
	 */
	private final LockServiceComponent lockService;

	/**
	 * Constructor.
	 *
	 * @param lockService Lock service.
	 */
	public PersistenceDataInstallerLock(final LockServiceComponent lockService) {
		super();
		this.lockService = lockService;
	}

	/**
	 * @see DataInstallerLock#runLocked(String, DataInstallerLockBehavior, Supplier)
	 */
	@Override
	@Transactional(
			propagation = Propagation.REQUIRES_NEW,
			timeoutString = "${org.coldis.configuration.data-installer-lock-timeout:${org.coldis.library.service.transaction.hour-timeout:3600}}"
	)
	public <ResultType> Optional<ResultType> runLocked(
			final String dataSetName,
			final DataInstallerLockBehavior behavior,
			final Supplier<ResultType> installation) {
		final boolean acquired;
		try {
			acquired = this.lockService.lockKeys(DataInstallerLockBehavior.WAIT.equals(behavior) ? LockBehavior.WAIT_AND_LOCK : LockBehavior.LOCK_SKIP,
					PersistenceDataInstallerLock.LOCK_NAMESPACE, List.of(dataSetName));
		}
		catch (final BusinessException exception) {
			throw new IllegalStateException("Data set '" + dataSetName + "' could not be locked.", exception);
		}
		return acquired ? Optional.ofNullable(installation.get()) : Optional.empty();
	}

}
