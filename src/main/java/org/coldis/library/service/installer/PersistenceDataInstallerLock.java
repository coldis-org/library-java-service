package org.coldis.library.service.installer;

import java.util.List;
import java.util.Objects;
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
	 * Takes (or waits for) one lock key.
	 *
	 * @param  behavior The lock behavior (skip or wait).
	 * @param  key      The key.
	 * @return          Whether the lock was taken.
	 */
	private boolean lockKey(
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
	 * Takes the data set lock, waiting for it or not.
	 *
	 * @param  dataSetKey The data set lock key.
	 * @param  waitIfBusy Whether to wait for it.
	 * @return            {@link DataInstallerLockOutcome#RAN} when taken, {@link DataInstallerLockOutcome#BUSY}
	 *                    otherwise.
	 */
	private DataInstallerLockOutcome lockDataSet(
			final String dataSetKey,
			final boolean waitIfBusy) {
		return this.lockKey(waitIfBusy ? LockBehavior.WAIT_AND_LOCK : LockBehavior.LOCK_SKIP, dataSetKey) ? DataInstallerLockOutcome.RAN
				: DataInstallerLockOutcome.BUSY;
	}

	/**
	 * Takes the locks of a data set for a behavior. Skip locks are advisory locks keyed by a 32-bit hash: two keys
	 * colliding while both are held would skip a data set (a risk accepted for its tiny probability).
	 *
	 * @param  dataSetName The data set name.
	 * @param  contentHash The content hash.
	 * @param  behavior    The behavior.
	 * @param  waitIfBusy  Whether to wait when the behavior says to wait.
	 * @return             What came of it.
	 */
	private DataInstallerLockOutcome acquireLocks(
			final String dataSetName,
			final String contentHash,
			final DataInstallerLockBehavior behavior,
			final boolean waitIfBusy) {
		final String dataSetKey = PersistenceDataInstallerLock.getDataSetLockKey(this.applicationName, dataSetName);
		return switch (behavior) {
			case NONE -> DataInstallerLockOutcome.RAN;
			case SKIP -> this.lockKey(LockBehavior.LOCK_SKIP, dataSetKey) ? DataInstallerLockOutcome.RAN : DataInstallerLockOutcome.SKIPPED;
			case WAIT -> this.lockDataSet(dataSetKey, waitIfBusy);
			// The same content being installed elsewhere: skip. Other content: wait for it (or report it busy).
			case SKIP_SAME_CONTENT ->
				this.lockKey(LockBehavior.LOCK_SKIP, PersistenceDataInstallerLock.getContentLockKey(this.applicationName, dataSetName, contentHash))
						? this.lockDataSet(dataSetKey, waitIfBusy)
						: DataInstallerLockOutcome.SKIPPED;
		};
	}

	/**
	 * @see DataInstallerLock#runLocked(String, String, DataInstallerLockBehavior, boolean, Supplier)
	 */
	@Override
	@Transactional(
			propagation = Propagation.REQUIRES_NEW,
			timeoutString = "${org.coldis.configuration.data-installer-lock-timeout:${org.coldis.library.service.transaction.hour-timeout:3600}}"
	)
	public <ResultType> DataInstallerLockResult<ResultType> runLocked(
			final String dataSetName,
			final String contentHash,
			final DataInstallerLockBehavior behavior,
			final boolean waitIfBusy,
			final Supplier<ResultType> installation) {
		final DataInstallerLockOutcome outcome = this.acquireLocks(dataSetName, contentHash, behavior, waitIfBusy);
		return new DataInstallerLockResult<>(outcome, DataInstallerLockOutcome.RAN.equals(outcome)
				? Objects.requireNonNull(installation.get(), "The installation of data set '" + dataSetName + "' returned nothing.")
				: null);
	}

}
