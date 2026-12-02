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
	 * Two locks (the default): the data set's content (file and content hash) and the data set (file). An
	 * instance that finds another one installing the same content skips it (installing it again would change
	 * nothing); one that finds another one installing different content of the data set waits, then installs it
	 * (so, during a rolling deploy, a new release's data set is not dropped while an old release installs
	 * its own).
	 */
	SKIP_SAME_CONTENT,

	/**
	 * Locks the data set; an instance that finds it locked skips it, whatever content the other one is
	 * installing.
	 */
	SKIP,

	/**
	 * Locks the data set; an instance that finds it locked waits for the lock, then installs it.
	 */
	WAIT

}
