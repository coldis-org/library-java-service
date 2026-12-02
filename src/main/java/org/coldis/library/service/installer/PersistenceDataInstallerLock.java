package org.coldis.library.service.installer;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import org.coldis.library.exception.BusinessException;
import org.coldis.library.persistence.LockBehavior;
import org.coldis.library.persistence.lock.LockServiceComponent;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Data installer lock on the persistence lock service: database advisory locks, held by a transaction of its
 * own for the whole installation of the data set. That transaction has its own timeout
 * (<code>org.coldis.configuration.data-installer-lock-timeout</code>, seconds; one hour by default), not the
 * default transaction timeout, which is far shorter than installing a large data set takes (and the REST calls
 * made inside it stop at its deadline). Keys include the application name, so services sharing a database do
 * not lock each other's data sets. Registered by {@link DataInstallerLockAutoConfiguration} only when the
 * persistence lock service is available.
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
	 * Application name (part of the lock keys).
	 */
	private final String applicationName;

	/**
	 * Constructor.
	 *
	 * @param lockService     Lock service.
	 * @param applicationName Application name (part of the lock keys).
	 */
	public PersistenceDataInstallerLock(final LockServiceComponent lockService, final String applicationName) {
		super();
		this.lockService = lockService;
		this.applicationName = applicationName;
	}

	/**
	 * Gets the lock key of a data set.
	 *
	 * @param  applicationName The application name.
	 * @param  dataSetName     The data set name.
	 * @return                 The lock key.
	 */
	public static String getDataSetLockKey(
			final String applicationName,
			final String dataSetName) {
		return Objects.toString(applicationName, "") + "/" + dataSetName;
	}

	/**
	 * Gets the lock key of a data set's content.
	 *
	 * @param  applicationName The application name.
	 * @param  dataSetName     The data set name.
	 * @param  contentHash     The content hash.
	 * @return                 The lock key.
	 */
	public static String getContentLockKey(
			final String applicationName,
			final String dataSetName,
			final String contentHash) {
		return PersistenceDataInstallerLock.getDataSetLockKey(applicationName, dataSetName) + "/" + contentHash;
	}

	/**
	 * Takes one lock key.
	 *
	 * @param  behavior The lock behavior (skip or wait).
	 * @param  key      The key.
	 * @return          Whether the lock was taken.
	 */
	private boolean lock(
			final LockBehavior behavior,
			final String key) {
		try {
			return this.lockService.lockKeys(behavior, PersistenceDataInstallerLock.LOCK_NAMESPACE, List.of(key));
		}
		catch (final BusinessException exception) {
			throw new IllegalStateException("Lock '" + key + "' could not be taken.", exception);
		}
	}

	/**
	 * Takes the locks of a data set for a behavior.
	 *
	 * @param  dataSetName The data set name.
	 * @param  contentHash The content hash.
	 * @param  behavior    The behavior.
	 * @return             Whether the installation may go on.
	 */
	private boolean lock(
			final String dataSetName,
			final String contentHash,
			final DataInstallerLockBehavior behavior) {
		final String dataSetKey = PersistenceDataInstallerLock.getDataSetLockKey(this.applicationName, dataSetName);
		return switch (behavior) {
			case NONE -> true;
			case SKIP -> this.lock(LockBehavior.LOCK_SKIP, dataSetKey);
			case WAIT -> this.lock(LockBehavior.WAIT_AND_LOCK, dataSetKey);
			// The same content being installed elsewhere: skip. Other content: wait for it.
			case SKIP_SAME_CONTENT ->
				this.lock(LockBehavior.LOCK_SKIP, PersistenceDataInstallerLock.getContentLockKey(this.applicationName, dataSetName, contentHash))
						&& this.lock(LockBehavior.WAIT_AND_LOCK, dataSetKey);
		};
	}

	/**
	 * @see DataInstallerLock#runLocked(String, String, DataInstallerLockBehavior, Supplier)
	 */
	@Override
	@Transactional(
			propagation = Propagation.REQUIRES_NEW,
			timeoutString = "${org.coldis.configuration.data-installer-lock-timeout:${org.coldis.library.service.transaction.hour-timeout:3600}}"
	)
	public <ResultType> Optional<ResultType> runLocked(
			final String dataSetName,
			final String contentHash,
			final DataInstallerLockBehavior behavior,
			final Supplier<ResultType> installation) {
		return this.lock(dataSetName, contentHash, behavior)
				? Optional.of(Objects.requireNonNull(installation.get(), "The installation of data set '" + dataSetName + "' returned nothing."))
				: Optional.empty();
	}

}
