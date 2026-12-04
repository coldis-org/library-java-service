package org.coldis.library.service.serialization;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.StringUtils;
import org.coldis.library.exception.BusinessException;
import org.coldis.library.exception.IntegrationException;
import org.coldis.library.model.SimpleMessage;
import org.coldis.library.service.localization.LocalizedMessageServiceComponent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

/**
 * Controller exception handler.
 */
@ControllerAdvice
public class ControllerExceptionHandler {

	/**
	 * Logger.
	 */
	private static final Logger LOGGER = LoggerFactory.getLogger(ControllerExceptionHandler.class);

	/**
	 * Unexpected error message code.
	 */
	public static final String UNEXPECTED_ERROR_CODE = "error.unexpected";

	/**
	 * Not found error code.
	 */
	public static final String NOT_FOUND_ERROR_CODE = "error.not-found";

	/**
	 * Generic unexpected error content, used when the message service has no
	 * message for {@link #UNEXPECTED_ERROR_CODE}. The parameter is the error
	 * reference.
	 */
	public static final String UNEXPECTED_ERROR_CONTENT = "An unexpected error occurred. Reference: {0}.";

	/**
	 * Property with the request path patterns whose unexpected and integration
	 * errors hide their details even when the service exposes them.
	 */
	public static final String HIDE_DETAILS_PATHS_PROPERTY = "org.coldis.library.service.exception.hide-details-paths";

	/**
	 * Message service.
	 */
	@Autowired
	private LocalizedMessageServiceComponent messageService;

	/**
	 * Whether unexpected and integration errors return their internal text to
	 * clients. When false, they return a generic message with a reference, and
	 * the full exception is logged with that same reference.
	 */
	@Value("${org.coldis.library.service.exception.expose-details:true}")
	private volatile Boolean exposeDetails;

	/**
	 * Request path patterns whose unexpected and integration errors hide their
	 * details even when {@link #exposeDetails} is true. Parsed once, when set.
	 */
	private volatile List<PathPattern> hideDetailsPathPatterns = List.of();

	/**
	 * Gets whether unexpected and integration errors return their internal text
	 * to clients.
	 *
	 * @return Whether unexpected and integration errors return their internal
	 *         text to clients.
	 */
	public Boolean getExposeDetails() {
		return this.exposeDetails;
	}

	/**
	 * Sets whether unexpected and integration errors return their internal text
	 * to clients. The property is the setting's source: this setter exists for
	 * tests, which switch it on the shared handler instead of starting another
	 * Spring context. It applies to every request at once.
	 *
	 * @param exposeDetails Whether unexpected and integration errors return their
	 *                          internal text to clients.
	 */
	public void setExposeDetails(
			final Boolean exposeDetails) {
		this.exposeDetails = exposeDetails;
	}

	/**
	 * Gets the request path patterns whose unexpected and integration errors
	 * hide their details even when the service exposes them.
	 *
	 * @return The request path patterns, as configured.
	 */
	public List<String> getHideDetailsPaths() {
		return this.hideDetailsPathPatterns.stream().map(PathPattern::getPatternString).toList();
	}

	/**
	 * Parses a request path pattern whose unexpected and integration errors hide
	 * their details.
	 *
	 * @param  hideDetailsPath          Request path pattern.
	 * @return                          The parsed pattern.
	 * @throws IllegalArgumentException If the pattern does not start with a slash
	 *                                      or is not a valid path pattern.
	 */
	private static PathPattern parseHideDetailsPath(
			final String hideDetailsPath) {
		// A pattern without the leading slash would never match a request path, and
		// would silently expose details on the paths it was meant to cover.
		if (!hideDetailsPath.startsWith("/")) {
			throw new IllegalArgumentException(
					"Invalid " + ControllerExceptionHandler.HIDE_DETAILS_PATHS_PROPERTY + " pattern '" + hideDetailsPath + "': it must start with '/'.");
		}
		try {
			return PathPatternParser.defaultInstance.parse(hideDetailsPath);
		}
		catch (final RuntimeException exception) {
			throw new IllegalArgumentException(
					"Invalid " + ControllerExceptionHandler.HIDE_DETAILS_PATHS_PROPERTY + " pattern '" + hideDetailsPath + "': " + exception.getMessage(),
					exception);
		}
	}

	/**
	 * Sets the request path patterns whose unexpected and integration errors hide
	 * their details even when the service exposes them: a comma-separated list of
	 * Spring path patterns (such as {@code /integration/**} or
	 * {@code /webhook/{@literal *}/receive}), each starting with a slash. The
	 * patterns are parsed here, once: an invalid one fails the bean creation, and
	 * so the startup.
	 *
	 * @param  hideDetailsPaths         Comma-separated request path patterns
	 *                                      (blank for none).
	 * @throws IllegalArgumentException If a pattern is invalid.
	 */
	@Value("${" + ControllerExceptionHandler.HIDE_DETAILS_PATHS_PROPERTY + ":}")
	public void setHideDetailsPaths(
			final String hideDetailsPaths) {
		this.hideDetailsPathPatterns = Arrays.stream(StringUtils.split(Objects.toString(hideDetailsPaths, ""), ',')).map(String::trim)
				.filter(StringUtils::isNotBlank).map(ControllerExceptionHandler::parseHideDetailsPath).toList();
	}

	/**
	 * Gets the path of the current request within the application: the request
	 * URI without the context path (the servlet path included). It is the path
	 * Spring MVC parsed to match the request mappings when there is one, so both
	 * see the same path; otherwise it is parsed from the request the same way.
	 *
	 * @return The path of the current request within the application, or null
	 *         outside a servlet request.
	 */
	private static PathContainer getCurrentRequestPath() {
		final RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();
		PathContainer requestPath = null;
		if (requestAttributes instanceof final ServletRequestAttributes servletRequestAttributes) {
			final HttpServletRequest request = servletRequestAttributes.getRequest();
			final RequestPath parsedRequestPath = (ServletRequestPathUtils.hasParsedRequestPath(request) ? ServletRequestPathUtils.getParsedRequestPath(request)
					: RequestPath.parse(request.getRequestURI(), request.getContextPath()));
			requestPath = parsedRequestPath.pathWithinApplication();
		}
		return requestPath;
	}

	/**
	 * Whether the current request path matches one of the patterns whose details
	 * are hidden.
	 *
	 * @return Whether the current request path matches one of the patterns whose
	 *         details are hidden.
	 */
	private Boolean isCurrentRequestPathHidingDetails() {
		final List<PathPattern> pathPatterns = this.hideDetailsPathPatterns;
		final PathContainer requestPath = (pathPatterns.isEmpty() ? null : ControllerExceptionHandler.getCurrentRequestPath());
		return (requestPath != null) && pathPatterns.stream().anyMatch(pathPattern -> pathPattern.matches(requestPath));
	}

	/**
	 * Whether the internal text of exceptions is hidden from clients: when the
	 * service hides details, or when the current request path matches one of
	 * the patterns whose details are hidden.
	 *
	 * @return Whether the internal text of exceptions is hidden from clients.
	 */
	private Boolean isDetailsHidden() {
		return Boolean.FALSE.equals(this.exposeDetails) || this.isCurrentRequestPathHidingDetails();
	}

	/**
	 * Gets the message service's message for a message code and parameters.
	 *
	 * @param  message Message.
	 * @return         The message service's message, or null if the code has
	 *                 none (the message service then answers the code itself).
	 */
	private String getLocalizedMessage(
			final SimpleMessage message) {
		final String localizedMessage = ((message == null) || StringUtils.isBlank(message.getCode()) ? null
				: this.messageService.getMessage(message.getCode(), message.getParameters()));
		return ((localizedMessage == null) || Objects.equals(message.getCode(), localizedMessage) ? null : localizedMessage);
	}

	/**
	 * Sets a message content: the localized message, else the original content,
	 * else the code.
	 *
	 * @param message          Message.
	 * @param localizedMessage The message service's message for the message, or
	 *                             null if it has none.
	 */
	private void setContent(
			final SimpleMessage message,
			final String localizedMessage) {
		message.setContent(localizedMessage != null ? localizedMessage
				: (StringUtils.isNotBlank(message.getContent()) ? message.getContent() : message.getCode()));
	}

	/**
	 * Enriches a message by its code and arguments.
	 *
	 * @param  message Message to be enriched.
	 * @return         The enriched message.
	 */
	protected SimpleMessage enrichMessage(
			final SimpleMessage message) {
		// Uses the message service's message, else the original content, else the
		// code.
		this.setContent(message, this.getLocalizedMessage(message));
		// Returns the enriched message
		return message;
	}

	/**
	 * Creates the generic message returned instead of an exception's internal
	 * text.
	 *
	 * @param  reference Error reference, logged with the exception.
	 * @return           The generic message.
	 */
	protected SimpleMessage createGenericMessage(
			final String reference) {
		final SimpleMessage message = new SimpleMessage(ControllerExceptionHandler.UNEXPECTED_ERROR_CODE,
				ControllerExceptionHandler.UNEXPECTED_ERROR_CONTENT.replace("{0}", reference), new Object[] { reference });
		return this.enrichMessage(message);
	}

	/**
	 * Processes constraint validation exceptions.
	 *
	 * @param  exception The exception to be processed.
	 * @return           Response with the exception message.
	 */
	@ExceptionHandler(ConstraintViolationException.class)
	public ResponseEntity<SimpleMessage[]> processValidationError(
			final ConstraintViolationException exception) {
		// Enriches the violation messages.
		final List<SimpleMessage> violations = exception.getConstraintViolations().stream().map(violation -> {
			// Gets the message code.
			final String messageCode = (violation.getMessageTemplate().startsWith("{") || StringUtils.isEmpty(violation.getMessageTemplate())
					? violation.getRootBeanClass().getSimpleName().toLowerCase() + "." + violation.getPropertyPath().toString().toLowerCase() + "."
							+ violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName().toLowerCase()
					: violation.getMessageTemplate());
			// Gets the message.
			final String message = (violation.getRootBeanClass().getSimpleName().toLowerCase() + "." + violation.getPropertyPath().toString().toLowerCase()
					+ ": " + violation.getMessage());
			// Gets the message parameters.
			final Object[] messageParameters = ArrayUtils.addAll(new Object[] { violation.getInvalidValue() }, violation.getExecutableParameters());
			// Returns the enriched message.
			return this.enrichMessage(new SimpleMessage(messageCode, message, messageParameters));
		}).collect(Collectors.toList());
		// Returns the messages.
		ControllerExceptionHandler.LOGGER.debug("Contraint violation exception returned. Violations: " + violations.stream()
				.map(violation -> violation.getContent()).reduce("\n", (
						message,
						messages) -> messages + message + "\n"),
				exception);
		return new ResponseEntity<>(violations.toArray(new SimpleMessage[] {}), new LinkedMultiValueMap<>(Map.of(HttpHeaders.RETRY_AFTER, List.of("-1"))),
				HttpStatus.BAD_REQUEST);
	}

	/**
	 * Processes business exceptions.
	 *
	 * @param  exception The exception to be processed.
	 * @return           Response with the exception message.
	 */
	@ExceptionHandler(BusinessException.class)
	public ResponseEntity<SimpleMessage[]> processBusinessException(
			final BusinessException exception) {
		// Enriches the exceptions messages.
		exception.getMessages().forEach(this::enrichMessage);
		// Returns the message with the exception status code.
		ControllerExceptionHandler.LOGGER.debug("Business exception returned.", exception);
		return new ResponseEntity<>(exception.getMessages().toArray(new SimpleMessage[] {}),
				new LinkedMultiValueMap<>(
						Map.of(HttpHeaders.RETRY_AFTER, List.of(exception.getRetryIn() == null ? "-1" : Objects.toString(exception.getRetryIn().toSeconds())))),
				HttpStatus.valueOf(exception.getStatusCode()));
	}

	/**
	 * Processes integration exceptions.
	 *
	 * @param  exception The exception to be processed.
	 * @return           Response with the exception message.
	 */
	@ExceptionHandler(IntegrationException.class)
	public ResponseEntity<SimpleMessage[]> processIntegrationException(
			final IntegrationException exception) {
		SimpleMessage message = exception.getInternalMessage();
		final String localizedMessage = this.getLocalizedMessage(message);
		// If details are hidden and the message has no localized message (meant for
		// clients), returns a generic message with a reference instead. The
		// unexpected error code never counts as localized: an upstream generic
		// message carries the upstream reference, not this service's.
		if (this.isDetailsHidden()
				&& ((localizedMessage == null) || Objects.equals(ControllerExceptionHandler.UNEXPECTED_ERROR_CODE, message.getCode()))) {
			final String reference = UUID.randomUUID().toString();
			ControllerExceptionHandler.LOGGER.error("Integration exception returned (reference {}).", reference, exception);
			message = this.createGenericMessage(reference);
		}
		// Otherwise, uses the localized message, else the original content.
		else {
			this.setContent(message, localizedMessage);
			ControllerExceptionHandler.LOGGER.error("Integration exception returned.", exception);
		}
		// Returns the messages with the exception status code.
		return new ResponseEntity<>(new SimpleMessage[] { message },
				new LinkedMultiValueMap<>(
						Map.of(HttpHeaders.RETRY_AFTER, List.of(exception.getRetryIn() == null ? "-1" : Objects.toString(exception.getRetryIn().toSeconds())))),
				HttpStatus.valueOf(exception.getStatusCode()));
	}

	/**
	 * Processes requests nothing serves (no handler, or a missing static file):
	 * 404, not an unexpected error, so a proxy can try another instance and nothing
	 * caches the miss as a server error.
	 *
	 * @param  exception The exception to be processed.
	 * @return           Response with the not found message.
	 */
	@ExceptionHandler({ NoResourceFoundException.class, NoHandlerFoundException.class })
	public ResponseEntity<SimpleMessage[]> processNotFoundException(
			final Exception exception) {
		ControllerExceptionHandler.LOGGER.debug("Not found returned.", exception);
		return new ResponseEntity<>(new SimpleMessage[] { this.enrichMessage(new SimpleMessage(ControllerExceptionHandler.NOT_FOUND_ERROR_CODE, "Not found.")) },
				HttpStatus.NOT_FOUND);
	}

	/**
	 * Processes unknown exceptions.
	 *
	 * @param  exception The exception to be processed.
	 * @return           Response with the exception message.
	 */
	@ExceptionHandler(Throwable.class)
	public ResponseEntity<SimpleMessage[]> processOtherException(
			final Throwable exception) {
		SimpleMessage message = null;
		// If details are hidden, returns a generic message with a reference.
		if (this.isDetailsHidden()) {
			final String reference = UUID.randomUUID().toString();
			ControllerExceptionHandler.LOGGER.error("Exception returned (reference {}).", reference, exception);
			message = this.createGenericMessage(reference);
		}
		// Otherwise, returns the exception message.
		else {
			ControllerExceptionHandler.LOGGER.error("Exception returned.", exception);
			message = new SimpleMessage(ControllerExceptionHandler.UNEXPECTED_ERROR_CODE, exception.getMessage());
		}
		// Returns the message.
		return new ResponseEntity<>(new SimpleMessage[] { message },
				new LinkedMultiValueMap<>(Map.of(HttpHeaders.RETRY_AFTER, List.of(Objects.toString(IntegrationException.DEFAULT_RETRY_IN.toSeconds())))),
				HttpStatus.INTERNAL_SERVER_ERROR);
	}

}
