package org.coldis.library.test.service.exception;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.coldis.library.exception.BusinessException;
import org.coldis.library.exception.IntegrationException;
import org.coldis.library.service.localization.LocalizedMessageServiceComponent;
import org.coldis.library.service.serialization.ControllerExceptionHandler;
import org.coldis.library.test.StartTestWithContainerExtension;
import org.coldis.library.test.TestHelper;
import org.coldis.library.test.TestWithContainer;
import org.coldis.library.test.service.ContainerTestHelper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.MessageSource;
import org.springframework.context.support.AbstractApplicationContext;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.util.ServletRequestPathUtils;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Exception handler test. Isolated: {@link #testDetailsHidden()} switches the
 * shared handler, so no other test class may run while it does.
 */
@Isolated
@TestWithContainer(reuse = true, stopDelay = ContainerTestHelper.CONTAINER_STOP_DELAY_SECONDS)
@ExtendWith(StartTestWithContainerExtension.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
public class ExceptionHandlerTest extends ContainerTestHelper {

	/**
	 * HTTP client for requests the generated client cannot make (malformed
	 * bodies).
	 */
	private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	/**
	 * Body that does not match the request type.
	 */
	private static final String MISMATCHED_BODY = "{\"attribute1\": {\"nested\": 1}}";

	/**
	 * Generic message pattern (the reference is a UUID).
	 */
	private static final Pattern GENERIC_MESSAGE_PATTERN = Pattern
			.compile("An unexpected error occurred\\. Reference: ([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.");

	/**
	 * Exception handler service client.
	 */
	@Autowired
	private ExceptionHandlerServiceClient exceptionHandlerServiceClient;

	/**
	 * Exception handler.
	 */
	@Autowired
	private ControllerExceptionHandler controllerExceptionHandler;

	/**
	 * Server port.
	 */
	@LocalServerPort
	private Integer port;

	/**
	 * Tests business exception messages.
	 */
	@Test
	public void testBusinessException() {
		// Tests exception messages.
		try {
			this.exceptionHandlerServiceClient.businessExceptionService("test", new Object[] { 1 });
		}
		// Makes sure the message is enhanced from the code.
		catch (final BusinessException exception) {
			Assertions.assertEquals("123", exception.getMessage());
		}
		// Tests exception messages.
		try {
			this.exceptionHandlerServiceClient.businessExceptionService("test.test", new Object[] { 1 });
		}
		// Makes sure the message is enhanced from the code.
		catch (final BusinessException exception) {
			Assertions.assertEquals("456", exception.getMessage());
		}
		// Tests exception messages.
		try {
			this.exceptionHandlerServiceClient.businessExceptionService("test.test.test", new Object[] { "789" });
		}
		// Makes sure the message is enhanced from the code.
		catch (final BusinessException exception) {
			Assertions.assertEquals("123456789", exception.getMessage());
		}
	}

	/**
	 * Tests integration exception messages.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	public void testIntegrationException() throws Exception {
		// Tests exception messages.
		try {
			this.exceptionHandlerServiceClient.integrationExceptionService("test", new Object[] { 1 });
		}
		// Makes sure the message is enhanced from the code.
		catch (final IntegrationException exception) {
			Assertions.assertEquals("123", exception.getMessage());
		}
		// Tests exception messages.
		try {
			this.exceptionHandlerServiceClient.integrationExceptionService("test.test", new Object[] { 1 });
		}
		// Makes sure the message is enhanced from the code.
		catch (final IntegrationException exception) {
			Assertions.assertEquals("456", exception.getMessage());
		}
		// Tests exception messages.
		try {
			this.exceptionHandlerServiceClient.integrationExceptionService("test.test.test", new Object[] { "789" });
		}
		// Makes sure the message is enhanced from the code.
		catch (final IntegrationException exception) {
			Assertions.assertEquals("123456789", exception.getMessage());
		}
	}

	/**
	 * Tests constraint violation exception messages.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	public void testConstraintViolationException() throws Exception {
		// Tests exception messages.
		try {
			this.exceptionHandlerServiceClient.constraintViolationExceptionService(new ExceptionTestClass());
		}
		// Makes sure the message is enhanced from the code.
		catch (final BusinessException exception) {
			Assertions.assertTrue(exception.getMessages().stream().anyMatch(message -> message.getCode().equals("exceptiontestclass.attribute1.notnull")));
			Assertions.assertTrue(exception.getMessages().stream().anyMatch(message -> message.getCode().equals("exceptiontestclass.attribute2.notempty")));
			Assertions.assertTrue(
					exception.getMessages().stream().anyMatch(message -> message.getContent().equals("exceptiontestclass.attribute1: must not be null")));
			Assertions.assertTrue(
					exception.getMessages().stream().anyMatch(message -> message.getContent().equals("exceptiontestclass.attribute2: must not be empty")));
		}
	}

	/**
	 * Posts a body that does not match the request type.
	 *
	 * @return           The response.
	 * @throws Exception If the request fails.
	 */
	private HttpResponse<String> postMismatchedBody() throws Exception {
		final HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/exception/constraint-violation"))
				.timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(ExceptionHandlerTest.MISMATCHED_BODY)).build();
		return ExceptionHandlerTest.HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
	}

	/**
	 * Posts to the business exception with status service.
	 *
	 * @param  status    Status code.
	 * @return           The response.
	 * @throws Exception If the request fails.
	 */
	private HttpResponse<String> postBusinessExceptionWithStatus(
			final Integer status) throws Exception {
		final HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/exception/business-status?status=" + status))
				.timeout(Duration.ofSeconds(10)).POST(HttpRequest.BodyPublishers.noBody()).build();
		return ExceptionHandlerTest.HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
	}

	/**
	 * Tests the retry after of business exceptions with no explicit retry in, by
	 * status, with the default and with a custom set of status codes not worth
	 * retrying.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Business exceptions answer Retry-After -1 for 400 and 404 and 30 otherwise, following the no-retry status codes")
	public void testBusinessExceptionRetryAfterByStatus() throws Exception {
		try {
			// Step 1: the default set (400 and 404) is not worth retrying.
			Assertions.assertEquals(404, this.postBusinessExceptionWithStatus(404).statusCode());
			Assertions.assertEquals("-1", this.postBusinessExceptionWithStatus(404).headers().firstValue("Retry-After").orElse(null));
			Assertions.assertEquals("-1", this.postBusinessExceptionWithStatus(400).headers().firstValue("Retry-After").orElse(null));
			Assertions.assertEquals("30", this.postBusinessExceptionWithStatus(409).headers().firstValue("Retry-After").orElse(null));
			// Step 2: a caller through the service client sees no retry in on a 404.
			final BusinessException notFound = Assertions.assertThrows(BusinessException.class,
					() -> this.exceptionHandlerServiceClient.businessExceptionWithStatusService(404));
			Assertions.assertEquals(404, notFound.getStatusCode());
			Assertions.assertNull(notFound.getRetryIn());
			// Step 3: a custom set (as the property sets at startup) decides instead.
			BusinessException.setNoRetryStatusCodes(Set.of(409));
			Assertions.assertEquals("30", this.postBusinessExceptionWithStatus(404).headers().firstValue("Retry-After").orElse(null));
			Assertions.assertEquals("-1", this.postBusinessExceptionWithStatus(409).headers().firstValue("Retry-After").orElse(null));
		}
		finally {
			BusinessException.setNoRetryStatusCodes(null);
		}
	}

	/**
	 * Gets the reference of a generic message, failing if the text is not the
	 * generic message.
	 *
	 * @param  text Text with the generic message.
	 * @return      The reference.
	 */
	private static String getReference(
			final String text) {
		final Matcher matcher = ExceptionHandlerTest.GENERIC_MESSAGE_PATTERN.matcher(text);
		Assertions.assertTrue(matcher.find(), "Not the generic message: " + text);
		return matcher.group(1);
	}

	/**
	 * Asserts the handler logged the exception detail with the reference.
	 *
	 * @param appender  Log appender.
	 * @param reference Reference.
	 * @param detail    Detail expected in the logged exception.
	 */
	private static void assertLogged(
			final ListAppender<ILoggingEvent> appender,
			final String reference,
			final String detail) {
		final List<ILoggingEvent> events = List.copyOf(appender.list);
		Assertions.assertTrue(events.stream()
				.anyMatch(event -> event.getFormattedMessage().contains(reference) && (event.getThrowableProxy() != null)
						&& event.getThrowableProxy().getMessage().contains(detail)),
				"No log with reference " + reference + " and detail " + detail);
	}

	/**
	 * Tests that unexpected and request parsing errors return their internal text
	 * by default.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Unexpected, parsing and integration errors return their text by default")
	public void testDetailsExposedByDefault() throws Exception {
		Assertions.assertTrue(this.controllerExceptionHandler.getExposeDetails());
		// An unexpected error returns the exception message.
		final IntegrationException classCastException = Assertions.assertThrows(IntegrationException.class,
				() -> this.exceptionHandlerServiceClient.classCastExceptionService());
		Assertions.assertEquals(500, classCastException.getStatusCode());
		Assertions.assertEquals("error.unexpected", classCastException.getInternalMessage().getCode());
		Assertions.assertTrue(classCastException.getMessage().contains("LinkedHashMap"));
		// A request parsing error returns the parser message.
		final HttpResponse<String> parseResponse = this.postMismatchedBody();
		Assertions.assertEquals(500, parseResponse.statusCode());
		Assertions.assertEquals("30", parseResponse.headers().firstValue("Retry-After").orElse(null));
		Assertions.assertTrue(parseResponse.body().contains("JSON parse error"));
		// An integration error returns its internal message.
		final IntegrationException integrationException = Assertions.assertThrows(IntegrationException.class,
				() -> this.exceptionHandlerServiceClient.integrationExceptionWithContentService("provider.failure", "Provider said: internal detail"));
		Assertions.assertEquals("provider.failure", integrationException.getInternalMessage().getCode());
		Assertions.assertEquals("Provider said: internal detail", integrationException.getMessage());
	}

	/**
	 * Tests that, with details hidden, unexpected, request parsing and
	 * integration errors return a generic message with a reference that is logged
	 * with the exception, while business, localized integration and validation
	 * messages are returned as before.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("With details hidden, unexpected, parsing and integration errors return a generic message with a logged reference")
	public void testDetailsHidden() throws Exception {
		final Logger handlerLogger = (Logger) LoggerFactory.getLogger(ControllerExceptionHandler.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		handlerLogger.addAppender(appender);
		final Boolean previousExposeDetails = this.controllerExceptionHandler.getExposeDetails();
		this.controllerExceptionHandler.setExposeDetails(false);
		try {
			// An unexpected error returns the generic message, and the exception is
			// logged with its reference.
			final IntegrationException classCastException = Assertions.assertThrows(IntegrationException.class,
					() -> this.exceptionHandlerServiceClient.classCastExceptionService());
			Assertions.assertEquals(500, classCastException.getStatusCode());
			Assertions.assertEquals("error.unexpected", classCastException.getInternalMessage().getCode());
			Assertions.assertFalse(classCastException.getMessage().contains("LinkedHashMap"));
			ExceptionHandlerTest.assertLogged(appender, ExceptionHandlerTest.getReference(classCastException.getMessage()), "LinkedHashMap");

			// A request parsing error returns the generic message, with the same
			// status code.
			final HttpResponse<String> parseResponse = this.postMismatchedBody();
			Assertions.assertEquals(500, parseResponse.statusCode());
			Assertions.assertEquals("30", parseResponse.headers().firstValue("Retry-After").orElse(null));
			Assertions.assertFalse(parseResponse.body().contains("JSON parse error"));
			Assertions.assertTrue(parseResponse.body().contains("error.unexpected"));
			ExceptionHandlerTest.assertLogged(appender, ExceptionHandlerTest.getReference(parseResponse.body()), "JSON parse error");

			// An integration error with internal text returns the generic message.
			final IntegrationException integrationException = Assertions.assertThrows(IntegrationException.class,
					() -> this.exceptionHandlerServiceClient.integrationExceptionWithContentService("provider.failure", "Provider said: internal detail"));
			Assertions.assertEquals(500, integrationException.getStatusCode());
			Assertions.assertEquals("error.unexpected", integrationException.getInternalMessage().getCode());
			Assertions.assertFalse(integrationException.getMessage().contains("internal detail"));
			ExceptionHandlerTest.assertLogged(appender, ExceptionHandlerTest.getReference(integrationException.getMessage()), "internal detail");

			// Paths whose details are hidden keep hiding them.
			final IntegrationException hiddenPathClassCastException = Assertions.assertThrows(IntegrationException.class,
					() -> this.exceptionHandlerServiceClient.hiddenClassCastExceptionService());
			Assertions.assertFalse(hiddenPathClassCastException.getMessage().contains("LinkedHashMap"));
			ExceptionHandlerTest.assertLogged(appender, ExceptionHandlerTest.getReference(hiddenPathClassCastException.getMessage()), "LinkedHashMap");

			// A generic message relayed from an upstream service gets a reference of
			// this service.
			final String upstreamReference = "00000000-0000-0000-0000-000000000000";
			final IntegrationException relayedException = Assertions.assertThrows(IntegrationException.class,
					() -> this.exceptionHandlerServiceClient.integrationExceptionWithContentService("error.unexpected",
							"An unexpected error occurred. Reference: " + upstreamReference + "."));
			final String relayedReference = ExceptionHandlerTest.getReference(relayedException.getMessage());
			Assertions.assertNotEquals(upstreamReference, relayedReference);
			ExceptionHandlerTest.assertLogged(appender, relayedReference, upstreamReference);

			// An integration error with a localized message keeps it.
			final IntegrationException localizedIntegrationException = Assertions.assertThrows(IntegrationException.class,
					() -> this.exceptionHandlerServiceClient.integrationExceptionService("test.test.test", new Object[] { "789" }));
			Assertions.assertEquals("test.test.test", localizedIntegrationException.getInternalMessage().getCode());
			Assertions.assertEquals("123456789", localizedIntegrationException.getMessage());

			// Business messages are unchanged.
			final BusinessException businessException = Assertions.assertThrows(BusinessException.class,
					() -> this.exceptionHandlerServiceClient.businessExceptionService("test.test.test", new Object[] { "789" }));
			Assertions.assertEquals("123456789", businessException.getMessage());

			// Validation messages are unchanged.
			final BusinessException validationException = Assertions.assertThrows(BusinessException.class,
					() -> this.exceptionHandlerServiceClient.constraintViolationExceptionService(new ExceptionTestClass()));
			Assertions.assertTrue(validationException.getMessages().stream()
					.anyMatch(message -> message.getContent().equals("exceptiontestclass.attribute1: must not be null")));
			Assertions.assertTrue(validationException.getMessages().stream()
					.anyMatch(message -> message.getContent().equals("exceptiontestclass.attribute2: must not be empty")));
		}
		finally {
			this.controllerExceptionHandler.setExposeDetails(previousExposeDetails);
			handlerLogger.detachAppender(appender);
		}
	}

	/**
	 * Tests that, with details exposed by the service, unexpected and integration
	 * errors on the configured paths (one with a single-segment wildcard) return
	 * a generic message with a logged reference, while other paths still return
	 * their internal text.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("With details exposed, errors on the configured paths return a generic message with a logged reference")
	public void testDetailsHiddenOnConfiguredPaths() throws Exception {
		Assertions.assertTrue(this.controllerExceptionHandler.getExposeDetails());
		Assertions.assertEquals(List.of("/exception/hidden/**", "/exception/*/hidden-receive"), this.controllerExceptionHandler.getHideDetailsPaths());
		final Logger handlerLogger = (Logger) LoggerFactory.getLogger(ControllerExceptionHandler.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		handlerLogger.addAppender(appender);
		try {
			// An unexpected error on a matching path returns the generic message, and
			// the exception is logged with its reference.
			final IntegrationException hiddenClassCastException = Assertions.assertThrows(IntegrationException.class,
					() -> this.exceptionHandlerServiceClient.hiddenClassCastExceptionService());
			Assertions.assertEquals(500, hiddenClassCastException.getStatusCode());
			Assertions.assertEquals("error.unexpected", hiddenClassCastException.getInternalMessage().getCode());
			Assertions.assertFalse(hiddenClassCastException.getMessage().contains("LinkedHashMap"));
			ExceptionHandlerTest.assertLogged(appender, ExceptionHandlerTest.getReference(hiddenClassCastException.getMessage()), "LinkedHashMap");

			// An integration error on a matching path returns the generic message.
			final IntegrationException hiddenIntegrationException = Assertions.assertThrows(IntegrationException.class,
					() -> this.exceptionHandlerServiceClient.hiddenIntegrationExceptionWithContentService("provider.failure",
							"Provider said: internal detail"));
			Assertions.assertEquals("error.unexpected", hiddenIntegrationException.getInternalMessage().getCode());
			Assertions.assertFalse(hiddenIntegrationException.getMessage().contains("internal detail"));
			ExceptionHandlerTest.assertLogged(appender, ExceptionHandlerTest.getReference(hiddenIntegrationException.getMessage()), "internal detail");

			// A path matching the single-segment wildcard returns the generic message.
			final IntegrationException wildcardClassCastException = Assertions.assertThrows(IntegrationException.class,
					() -> this.exceptionHandlerServiceClient.hiddenReceiveClassCastExceptionService("partner-a"));
			Assertions.assertEquals("error.unexpected", wildcardClassCastException.getInternalMessage().getCode());
			Assertions.assertFalse(wildcardClassCastException.getMessage().contains("LinkedHashMap"));
			ExceptionHandlerTest.assertLogged(appender, ExceptionHandlerTest.getReference(wildcardClassCastException.getMessage()), "LinkedHashMap");

			// Paths that match no pattern still return the internal text.
			final IntegrationException exposedClassCastException = Assertions.assertThrows(IntegrationException.class,
					() -> this.exceptionHandlerServiceClient.classCastExceptionService());
			Assertions.assertTrue(exposedClassCastException.getMessage().contains("LinkedHashMap"));
			final IntegrationException exposedIntegrationException = Assertions.assertThrows(IntegrationException.class,
					() -> this.exceptionHandlerServiceClient.integrationExceptionWithContentService("provider.failure", "Provider said: internal detail"));
			Assertions.assertEquals("Provider said: internal detail", exposedIntegrationException.getMessage());
		}
		finally {
			handlerLogger.detachAppender(appender);
		}
	}

	/**
	 * Tests that valid path patterns are kept as configured (blank entries
	 * ignored), and that an unparseable or relative pattern fails the startup.
	 */
	@Test
	@DisplayName("Valid path patterns are kept, blank entries are ignored, and an invalid pattern fails the startup")
	public void testHideDetailsPathsValidatedAtStartup() {
		final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner().withUserConfiguration(ControllerExceptionHandler.class,
				LocalizedMessageServiceComponent.class);
		// Valid patterns start the context, and blank entries are ignored.
		contextRunner.withPropertyValues(ControllerExceptionHandler.HIDE_DETAILS_PATHS_PROPERTY + "=/integration/**, , /webhook/*/receive,").run(context -> {
			Assertions.assertNull(context.getStartupFailure());
			Assertions.assertEquals(List.of("/integration/**", "/webhook/*/receive"), context.getBean(ControllerExceptionHandler.class).getHideDetailsPaths());
		});
		// A pattern that does not parse fails the startup.
		contextRunner.withPropertyValues(ControllerExceptionHandler.HIDE_DETAILS_PATHS_PROPERTY + "=/integration/**, /webhook/{partner/receive")
				.run(context -> {
					final Throwable startupFailureCause = ExceptionUtils.getThrowableList(context.getStartupFailure()).stream()
							.filter(IllegalArgumentException.class::isInstance).findFirst().orElse(null);
					Assertions.assertNotNull(startupFailureCause, () -> "Unexpected startup failure: " + context.getStartupFailure());
					Assertions.assertTrue(startupFailureCause.getMessage().contains("/webhook/{partner/receive"), startupFailureCause::getMessage);
				});
		// A pattern without the leading slash, which would never match, fails the
		// startup.
		contextRunner.withPropertyValues(ControllerExceptionHandler.HIDE_DETAILS_PATHS_PROPERTY + "=integration/**").run(context -> {
			final Throwable startupFailureCause = ExceptionUtils.getRootCause(context.getStartupFailure());
			Assertions.assertInstanceOf(IllegalArgumentException.class, startupFailureCause);
			Assertions.assertTrue(startupFailureCause.getMessage().contains("integration/**"), startupFailureCause::getMessage);
		});
	}

	/**
	 * Creates a message source that answers the code itself for codes it has no
	 * message for, as the services' message sources do.
	 *
	 * @return The message source.
	 */
	private static MessageSource createCodeAsDefaultMessageSource() {
		final StaticMessageSource messageSource = new StaticMessageSource();
		messageSource.setUseCodeAsDefaultMessage(true);
		return messageSource;
	}

	/**
	 * Gets the content of the message the handler returns for an unexpected
	 * error raised while a request is bound to the thread.
	 *
	 * @param  controllerExceptionHandler Exception handler.
	 * @param  request                    Request bound to the thread, or null for
	 *                                        none.
	 * @return                            The content of the returned message.
	 */
	private static String getUnexpectedErrorContentFor(
			final ControllerExceptionHandler controllerExceptionHandler,
			final MockHttpServletRequest request) {
		RequestContextHolder.setRequestAttributes(request == null ? null : new ServletRequestAttributes(request));
		try {
			return controllerExceptionHandler.processOtherException(new IllegalStateException("internal detail")).getBody()[0].getContent();
		}
		finally {
			RequestContextHolder.resetRequestAttributes();
		}
	}

	/**
	 * Tests that the request path is matched without the context path, and that
	 * outside a request only the service-wide setting applies. The shared server
	 * has no context path, so these requests are bound to the thread.
	 */
	@Test
	@DisplayName("Path patterns match the request path without the context path")
	public void testHideDetailsPathsMatchWithoutContextPath() {
		new WebApplicationContextRunner().withUserConfiguration(ControllerExceptionHandler.class, LocalizedMessageServiceComponent.class)
				.withBean(AbstractApplicationContext.MESSAGE_SOURCE_BEAN_NAME, MessageSource.class, ExceptionHandlerTest::createCodeAsDefaultMessageSource)
				.withPropertyValues(ControllerExceptionHandler.HIDE_DETAILS_PATHS_PROPERTY + "=/webhook/**").run(context -> {
					final ControllerExceptionHandler contextExceptionHandler = context.getBean(ControllerExceptionHandler.class);
					// A matching path under a context path hides the details.
					final MockHttpServletRequest matchingRequest = new MockHttpServletRequest("POST", "/app/webhook/partner-a/receive");
					matchingRequest.setContextPath("/app");
					final String matchingContent = ExceptionHandlerTest.getUnexpectedErrorContentFor(contextExceptionHandler, matchingRequest);
					Assertions.assertFalse(matchingContent.contains("internal detail"));
					Assertions.assertNotNull(ExceptionHandlerTest.getReference(matchingContent));
					// The same, from the path Spring MVC parsed for routing.
					final MockHttpServletRequest parsedPathRequest = new MockHttpServletRequest("POST", "/app/webhook/partner-a/receive");
					parsedPathRequest.setContextPath("/app");
					ServletRequestPathUtils.parseAndCache(parsedPathRequest);
					final String parsedPathContent = ExceptionHandlerTest.getUnexpectedErrorContentFor(contextExceptionHandler, parsedPathRequest);
					Assertions.assertFalse(parsedPathContent.contains("internal detail"));
					Assertions.assertNotNull(ExceptionHandlerTest.getReference(parsedPathContent));
					// A trailing slash is covered by the trailing wildcard.
					final MockHttpServletRequest trailingSlashRequest = new MockHttpServletRequest("POST", "/app/webhook/partner-a/receive/");
					trailingSlashRequest.setContextPath("/app");
					final String trailingSlashContent = ExceptionHandlerTest.getUnexpectedErrorContentFor(contextExceptionHandler, trailingSlashRequest);
					Assertions.assertFalse(trailingSlashContent.contains("internal detail"));
					Assertions.assertNotNull(ExceptionHandlerTest.getReference(trailingSlashContent));
					// A routing-parsed path under a context path that matches no pattern
					// exposes the details.
					final MockHttpServletRequest parsedOtherRequest = new MockHttpServletRequest("POST", "/webhook/other/receive");
					parsedOtherRequest.setContextPath("/webhook");
					ServletRequestPathUtils.parseAndCache(parsedOtherRequest);
					Assertions.assertEquals("internal detail", ExceptionHandlerTest.getUnexpectedErrorContentFor(contextExceptionHandler, parsedOtherRequest));
					// The context path is not part of the matched path.
					final MockHttpServletRequest contextPathRequest = new MockHttpServletRequest("POST", "/webhook/other/receive");
					contextPathRequest.setContextPath("/webhook");
					Assertions.assertEquals("internal detail", ExceptionHandlerTest.getUnexpectedErrorContentFor(contextExceptionHandler, contextPathRequest));
					// A path that matches no pattern exposes the details.
					final MockHttpServletRequest otherRequest = new MockHttpServletRequest("POST", "/app/other/receive");
					otherRequest.setContextPath("/app");
					Assertions.assertEquals("internal detail", ExceptionHandlerTest.getUnexpectedErrorContentFor(contextExceptionHandler, otherRequest));
					// Outside a request, the details are exposed.
					Assertions.assertEquals("internal detail", ExceptionHandlerTest.getUnexpectedErrorContentFor(contextExceptionHandler, null));
				});
	}

}
