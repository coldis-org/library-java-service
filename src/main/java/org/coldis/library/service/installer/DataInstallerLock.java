package org.coldis.library.service.installer;

import java.util.function.Supplier;

/**
 * Lock that keeps instances of a service from installing the same data set at the same time.
 * <p>
 * Cost: the persistence implementation holds one database connection, in a transaction of its own, for the
 * whole installation of each data set being installed (including the REST calls the installation makes), and
 * an instance waiting for the lock holds one too. Size the service's connection pool for the data sets
 * installed at the same time (the asynchronous installer pool plus the synchronous one). The wait for a lock is not
 * bounded by the transaction timeout (the lock is taken by a plain statement); the installer only waits on its
 * background pool, never on the startup thread or a request.
 */
public interface DataInstallerLock {

	/**
	 * Runs an installation holding the locks of a data set.
	 *
	 * @param  <ResultType> Result type.
	 * @param  dataSetName  The data set name.
	 * @param  contentHash  The hash of the data set's resolved content.
	 * @param  behavior     What to do when another instance holds a lock ({@link DataInstallerLockBehavior#NONE}
	 *                          runs the installation without a lock).
	 * @param  waitIfBusy   Whether to wait when the behavior says to wait for another instance; when
	 *                          <code>false</code>, the result is {@link DataInstallerLockOutcome#BUSY} instead (callers
	 *                          that must not block, such as startup or a request, then wait elsewhere).
	 * @param  installation The installation (must not return <code>null</code>).
	 * @return              What came of it, with the installation result when it ran.
	 */
	<ResultType> DataInstallerLockResult<ResultType> runLocked(
			String dataSetName,
			String contentHash,
			DataInstallerLockBehavior behavior,
			boolean waitIfBusy,
			Supplier<ResultType> installation);

}
