package org.coldis.library.service.installer;

/**
 * Result of trying to install a data set under its lock.
 *
 * @param <ResultType> Installation result type.
 * @param outcome      What came of it.
 * @param value        The installation result (<code>null</code> unless {@link DataInstallerLockOutcome#RAN}).
 */
public record DataInstallerLockResult<ResultType>(
		DataInstallerLockOutcome outcome,
		ResultType value) {}
