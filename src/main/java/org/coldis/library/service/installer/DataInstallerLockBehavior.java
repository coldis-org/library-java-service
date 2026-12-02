package org.coldis.library.service.installer;

/**
 * What the data installer does about other instances installing the same data set.
 */
public enum DataInstallerLockBehavior {

	/**
	 * No lock: every instance installs the data set.
	 */
	NONE,

	/**
	 * Locks the data set; an instance that finds it locked skips it (another one is installing it).
	 */
	SKIP,

	/**
	 * Locks the data set; an instance that finds it locked waits for the lock, then installs it.
	 */
	WAIT

}
