package org.coldis.library.service.installer;

import java.util.List;

/**
 * Published (as a Spring application event) after the data installer processes a data set, so the
 * application can report what changed. Listeners run in the installing thread; their exceptions are logged
 * and do not affect the installation.
 *
 * @param dataSetName   The data set name.
 * @param status        The data set status.
 * @param objectResults What was done with each object (empty unless the status is
 *                          {@link DataSetInstallationStatus#INSTALLED}).
 * @param message       Why the data set was skipped or failed (<code>null</code> when installed).
 */
public record DataSetInstallationEvent(
		String dataSetName,
		DataSetInstallationStatus status,
		List<DataInstallerObjectResult> objectResults,
		String message) {

	/**
	 * Counts the objects with an outcome.
	 *
	 * @param  outcome The outcome.
	 * @return         How many objects have it.
	 */
	public long count(
			final DataInstallerObjectOutcome outcome) {
		return this.objectResults.stream().filter(result -> outcome.equals(result.outcome())).count();
	}

}
