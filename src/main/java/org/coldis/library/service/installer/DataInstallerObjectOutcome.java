package org.coldis.library.service.installer;

/**
 * What the data installer did with a data object.
 */
public enum DataInstallerObjectOutcome {

	/**
	 * The object did not exist and was created.
	 */
	CREATED,

	/**
	 * The object existed and was updated.
	 */
	UPDATED,

	/**
	 * The object existed and was kept: the data set is create-only, or the object already has the data set's
	 * version.
	 */
	UNCHANGED,

	/**
	 * The object existed with a newer version than the data set's, and was kept.
	 */
	OUTDATED,

	/**
	 * The object could not be installed.
	 */
	FAILED

}
