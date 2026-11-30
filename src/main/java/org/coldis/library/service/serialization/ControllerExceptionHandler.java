package org.coldis.library.service.serialization;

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
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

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
	 * Generic unexpected error content, used when the message service has no
	 * message for {@link #UNEXPECTED_ERROR_CODE}. The parameter is the error
	 * reference.
	 */
	public static final String UNEXPECTED_ERROR_CONTENT = "An unexpected error occurred. Reference: {0}.";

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
	 * to clients.
	 *
	 * @param exposeDetails Whether unexpected and integration errors return their
	 *                          internal text to clients.
	 */
	public void setExposeDetails(
			final Boolean exposeDetails) {
		this.exposeDetails = exposeDetails;
	}

	/**
	 * Whether the internal text of exceptions is hidden from clients.
	 *
	 * @return Whether the internal text of exceptions is hidden from clients.
	 */
	private Boolean isDetailsHidden() {
		return Boolean.FALSE.equals(this.exposeDetails);
	}

	/**
	 * Whether a message code resolves to a message of the message service (a
	 * message meant for clients), rather than to the code itself. The unexpected
	 * error code never counts: an upstream generic message carries the upstream
	 * reference, not this service's.
	 *
	 * @param  message Message.
	 * @return         Whether the message code resolves to a message of the
	 *                 message service.
	 */
	private Boolean isLocalized(
			final SimpleMessage message) {
		return (message != null) && StringUtils.isNotBlank(message.getCode())
				&& !Objects.equals(ControllerExceptionHandler.UNEXPECTED_ERROR_CODE, message.getCode())
				&& !Objects.equals(message.getCode(), this.messageService.getMessage(message.getCode(), message.getParameters()));
	}

	/**
	 * Enriches a message by its code and arguments.
	 *
	 * @param  message Message to be enriched.
	 * @return         The enriched message.
	 */
	protected SimpleMessage enrichMessage(
			final SimpleMessage message) {
		// The default message is the original one.
		String actualMessage = this.messageService.getMessage(message.getCode(), message.getParameters());
		actualMessage = (Objects.equals(message.getCode(), actualMessage) && StringUtils.isNotBlank(message.getContent()) ? message.getContent()
				: actualMessage);
		// Returns the enriched message
		message.setContent(actualMessage);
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
		// If details are hidden and the message is not a localized one (meant for
		// clients), returns a generic message with a reference instead.
		if (this.isDetailsHidden() && !this.isLocalized(message)) {
			final String reference = UUID.randomUUID().toString();
			ControllerExceptionHandler.LOGGER.error("Integration exception returned (reference {}).", reference, exception);
			message = this.createGenericMessage(reference);
		}
		// Otherwise, enriches the exception message.
		else {
			this.enrichMessage(message);
			ControllerExceptionHandler.LOGGER.error("Integration exception returned.", exception);
		}
		// Returns the messages with the exception status code.
		return new ResponseEntity<>(new SimpleMessage[] { message },
				new LinkedMultiValueMap<>(
						Map.of(HttpHeaders.RETRY_AFTER, List.of(exception.getRetryIn() == null ? "-1" : Objects.toString(exception.getRetryIn().toSeconds())))),
				HttpStatus.valueOf(exception.getStatusCode()));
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
