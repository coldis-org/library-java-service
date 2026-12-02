package org.coldis.library.service.installer;

/**
 * Status of the installation of a data set.
 */
public enum DataSetInstallationStatus {

	/**
	 * The data set was installed (each object has its own outcome, failures included).
	 */
	INSTALLED,

	/**
	 * The data set was skipped: another instance held its lock.
	 */
	SKIPPED_LOCKED,

	/**
	 * The data set failed as a whole (its content, includes or search operation could not be resolved), and none
	 * of its objects was installed.
	 */
	FAILED

}
