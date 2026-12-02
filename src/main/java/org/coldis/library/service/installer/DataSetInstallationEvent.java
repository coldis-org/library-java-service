package org.coldis.library.service.installer;

import java.util.List;

/**
 * Published (as a Spring application event) after the data installer processes a data set, so the
 * application can report what changed. Listeners run in the installing thread; their exceptions are logged
 * and do not affect the installation.
 * <p>
 * The objects carry the data set's content and what the target service returned, with only credential-like
 * properties masked (<code>password</code>, <code>secret</code>, <code>token</code>, ...): personal and
 * business data is not masked. Pick the properties to report (identifiers, names, versions) instead of
 * forwarding objects as they are to chat, e-mail or external logs.
 *
 * @param dataSetName   The data set name.
 * @param contentHash   The hash (SHA-256) of the data set's resolved content (<code>null</code> when the
 *                          content could not be read).
 * @param status        The data set status.
 * @param objectResults What was done with each object (empty unless the status is
 *                          {@link DataSetInstallationStatus#INSTALLED}).
 * @param message       Why the data set was skipped or failed (<code>null</code> when installed).
 */
public record DataSetInstallationEvent(
		String dataSetName,
		String contentHash,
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
