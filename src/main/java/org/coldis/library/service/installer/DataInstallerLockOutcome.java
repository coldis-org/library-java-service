package org.coldis.library.service.installer;

/**
 * What came of trying to install a data set under its lock.
 */
public enum DataInstallerLockOutcome {

	/**
	 * The lock was taken (or not needed) and the installation ran.
	 */
	RAN,

	/**
	 * Skipped: another instance is installing the data set (the same content, or any content when the behavior
	 * is {@link DataInstallerLockBehavior#SKIP}).
	 */
	SKIPPED,

	/**
	 * Not run: another instance is installing different content of the data set, and the caller asked not to wait
	 * (it should wait for it somewhere that can block).
	 */
	BUSY

}
