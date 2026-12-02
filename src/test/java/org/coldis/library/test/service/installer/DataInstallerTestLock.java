package org.coldis.library.test.service.installer;

import java.util.function.Supplier;

import org.coldis.library.service.installer.DataInstallerLock;
import org.coldis.library.service.installer.DataInstallerLockBehavior;
import org.coldis.library.service.installer.DataInstallerLockResult;

/**
 * Data installer lock for tests: the real (auto-configured) lock, which can be made to fail.
 */
public class DataInstallerTestLock implements DataInstallerLock {

	/**
	 * How the lock fails.
	 */
	public enum Failure {

		/**
		 * It does not fail.
		 */
		NONE,

		/**
		 * It fails before running the installation (as if it could not be taken).
		 */
		BEFORE_INSTALLATION,

		/**
		 * It fails after running the installation (as if the lock transaction could not be committed).
		 */
		AFTER_INSTALLATION

	}

	/**
	 * How the lock fails.
	 */
	private static volatile Failure failure = Failure.NONE;

	/**
	 * The real lock.
	 */
	private final DataInstallerLock delegate;

	/**
	 * Constructor.
	 *
	 * @param delegate The real lock.
	 */
	public DataInstallerTestLock(final DataInstallerLock delegate) {
		super();
		this.delegate = delegate;
	}

	/**
	 * Sets how the lock fails.
	 *
	 * @param failure How it fails.
	 */
	public static void setFailure(
			final Failure failure) {
		DataInstallerTestLock.failure = failure;
	}

	/**
	 * Gets the real lock.
	 *
	 * @return The real lock.
	 */
	public DataInstallerLock getDelegate() {
		return this.delegate;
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
		final Failure currentFailure = DataInstallerTestLock.failure;
		if (Failure.BEFORE_INSTALLATION.equals(currentFailure)) {
			throw new IllegalStateException("Lock failure (test).");
		}
		final DataInstallerLockResult<ResultType> result = this.delegate.runLocked(dataSetName, contentHash, behavior, waitIfBusy, installation);
		if (Failure.AFTER_INSTALLATION.equals(currentFailure)) {
			throw new IllegalStateException("Lock commit failure (test).");
		}
		return result;
	}

}
