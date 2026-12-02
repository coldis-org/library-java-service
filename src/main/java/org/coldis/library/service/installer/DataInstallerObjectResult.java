package org.coldis.library.service.installer;

import java.util.Map;

/**
 * What the data installer did with a data object. The objects have their credentials masked.
 *
 * @param outcome        The outcome.
 * @param dataObject     The data object, as in the data set.
 * @param existingObject The object that existed before the installation (<code>null</code> if none).
 * @param message        Why the object failed or was kept (<code>null</code> when created or updated).
 */
public record DataInstallerObjectResult(
		DataInstallerObjectOutcome outcome,
		Map<String, Object> dataObject,
		Map<String, Object> existingObject,
		String message) {}
