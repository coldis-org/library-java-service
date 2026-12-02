package org.coldis.library.test.service.installer;

import java.util.function.Supplier;

import org.coldis.library.service.installer.DataInstallerLock;
import org.coldis.library.service.installer.DataInstallerLockBehavior;
import org.coldis.library.service.installer.DataInstallerLockResult;

/**
 * Data installer lock for tests: the real lock, which can be made to fail.
 */
public class DataInstallerTestLock implements DataInstallerLock {

	/**
	 * Whether taking the lock fails.
	 */
	private static volatile boolean failing;

	/**
	 * The real lock.
	 */
	private final DataInstallerLock lock;

	/**
	 * Constructor.
	 *
	 * @param lock The real lock.
	 */
	public DataInstallerTestLock(final DataInstallerLock lock) {
		super();
		this.lock = lock;
	}

	/**
	 * Sets whether taking the lock fails.
	 *
	 * @param failing Whether it fails.
	 */
	public static void setFailing(
			final boolean failing) {
		DataInstallerTestLock.failing = failing;
	}

	/**
	 * @see DataInstallerLock#runLocked(String, String, DataInstallerLockBehavior, boolean, Supplier)
	 */
	@Override
	public <ResultType> DataInstallerLockResult<ResultType> runLocked(
			final String dataSetName,
			final String contentHash,
			final DataInstallerLockBehavior behavior,
			final boolean waitIfBusy,
			final Supplier<ResultType> installation) {
		if (DataInstallerTestLock.failing) {
			throw new IllegalStateException("Lock failure (test).");
		}
		return this.lock.runLocked(dataSetName, contentHash, behavior, waitIfBusy, installation);
	}

}
