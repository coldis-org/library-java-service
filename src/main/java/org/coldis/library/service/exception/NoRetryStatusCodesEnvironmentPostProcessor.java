package org.coldis.library.service.exception;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.coldis.library.exception.BusinessException;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Sets the status codes whose business exceptions get no default retry in
 * ({@link BusinessException#setNoRetryStatusCodes(java.util.Collection)}, in
 * core) from {@value #NO_RETRY_STATUS_CODES_PROPERTY}, at startup, before any
 * bean exists. A comma-separated list of status codes; empty for none (every
 * status then gets the default retry in); unset keeps the core set (400 and
 * 404 by default, or the last value set in the process). An entry that is not
 * an HTTP status code (an integer from 100 to 599) fails the startup. Runs
 * before {@code @PropertySource} files are loaded: set the property in Spring
 * Boot config data ({@code application.properties}, profiles) or an environment
 * variable. The set is process-wide; the one set from the property is logged
 * at startup.
 */
public class NoRetryStatusCodesEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

	/**
	 * Property with the status codes that get no default retry in.
	 */
	public static final String NO_RETRY_STATUS_CODES_PROPERTY = "org.coldis.library.service.exception.no-retry-status-codes";

	/**
	 * Order: after the config data.
	 */
	public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 10;

	/**
	 * Logger (deferred until the logging system starts).
	 */
	private final Log logger;

	/**
	 * Constructor.
	 *
	 * @param logFactory Deferred log factory (given by Spring Boot).
	 */
	public NoRetryStatusCodesEnvironmentPostProcessor(final DeferredLogFactory logFactory) {
		this.logger = logFactory.getLog(NoRetryStatusCodesEnvironmentPostProcessor.class);
	}

	/**
	 * Lowest HTTP status code.
	 */
	private static final Integer MINIMUM_STATUS_CODE = 100;

	/**
	 * Highest HTTP status code.
	 */
	private static final Integer MAXIMUM_STATUS_CODE = 599;

	/**
	 * Parses a status code that gets no default retry in.
	 *
	 * @param  statusCode Status code.
	 * @return            The status code.
	 */
	private static Integer parseStatusCode(
			final String statusCode) {
		Integer parsedStatusCode = null;
		try {
			parsedStatusCode = Integer.valueOf(statusCode);
		}
		catch (final NumberFormatException exception) {
			throw new IllegalArgumentException("Invalid status code in " + NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY + ": '"
					+ statusCode + "'.", exception);
		}
		if ((parsedStatusCode < NoRetryStatusCodesEnvironmentPostProcessor.MINIMUM_STATUS_CODE)
				|| (parsedStatusCode > NoRetryStatusCodesEnvironmentPostProcessor.MAXIMUM_STATUS_CODE)) {
			throw new IllegalArgumentException(
					"Invalid status code in " + NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY + ": '" + statusCode + "'.");
		}
		return parsedStatusCode;
	}

	/**
	 * Parses the status codes that get no default retry in.
	 *
	 * @param  statusCodes Comma-separated status codes (not null).
	 * @return             The status codes.
	 */
	public static Set<Integer> parseStatusCodes(
			final String statusCodes) {
		return Arrays.stream(StringUtils.split(statusCodes, ',')).map(StringUtils::trim).filter(StringUtils::isNotEmpty)
				.map(NoRetryStatusCodesEnvironmentPostProcessor::parseStatusCode).collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * @see org.springframework.core.Ordered#getOrder()
	 */
	@Override
	public int getOrder() {
		return NoRetryStatusCodesEnvironmentPostProcessor.ORDER;
	}

	/**
	 * @see org.springframework.boot.env.EnvironmentPostProcessor#postProcessEnvironment(org.springframework.core.env.ConfigurableEnvironment,
	 *      org.springframework.boot.SpringApplication)
	 */
	@Override
	public void postProcessEnvironment(
			final ConfigurableEnvironment environment,
			final SpringApplication application) {
		final String statusCodes = environment.getProperty(NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY);
		if (statusCodes != null) {
			BusinessException.setNoRetryStatusCodes(NoRetryStatusCodesEnvironmentPostProcessor.parseStatusCodes(statusCodes));
			this.logger.info("Business exceptions get no default retry in for the status codes " + BusinessException.getNoRetryStatusCodes() + " ("
					+ NoRetryStatusCodesEnvironmentPostProcessor.NO_RETRY_STATUS_CODES_PROPERTY + ").");
		}
	}

}
