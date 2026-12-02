package org.coldis.library.service.installer;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Lock that keeps instances of a service from installing the same data set at the same time.
 * <p>
 * Cost: the persistence implementation holds one database connection, in a transaction of its own, for the
 * whole installation of each data set being installed (including the REST calls the installation makes), and
 * an instance waiting for the lock holds one too. Size the service's connection pool for the data sets
 * installed at the same time (the asynchronous installer pool plus the synchronous one).
 */
public interface DataInstallerLock {

	/**
	 * Runs an installation holding the lock of a data set.
	 *
	 * @param  <ResultType> Result type.
	 * @param  dataSetName  The data set name.
	 * @param  contentHash  The hash of the data set's resolved content.
	 * @param  behavior     What to do when another instance holds the lock ({@link DataInstallerLockBehavior#NONE}
	 *                          runs the installation without a lock).
	 * @param  installation The installation (must not return <code>null</code>).
	 * @return              The installation result, or empty when it was skipped because another instance held the
	 *                      lock.
	 */
	<ResultType> Optional<ResultType> runLocked(
			String dataSetName,
			String contentHash,
			DataInstallerLockBehavior behavior,
			Supplier<ResultType> installation);

}
