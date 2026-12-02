package org.coldis.library.service.installer;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Lock that keeps instances of a service from installing the same data set at the same time.
 */
public interface DataInstallerLock {

	/**
	 * Runs an installation holding the lock of a data set.
	 *
	 * @param  <ResultType> Result type.
	 * @param  dataSetName  The data set name (the lock key).
	 * @param  behavior     What to do when another instance holds the lock ({@link DataInstallerLockBehavior#SKIP}
	 *                          or {@link DataInstallerLockBehavior#WAIT}).
	 * @param  installation The installation.
	 * @return              The installation result, or empty when it was skipped because another instance held the
	 *                      lock.
	 */
	<ResultType> Optional<ResultType> runLocked(
			String dataSetName,
			DataInstallerLockBehavior behavior,
			Supplier<ResultType> installation);

}
