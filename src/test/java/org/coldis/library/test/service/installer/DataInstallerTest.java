package org.coldis.library.test.service.installer;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.commons.lang3.ArrayUtils;
import org.coldis.library.helper.DateTimeHelper;
import org.coldis.library.persistence.LockBehavior;
import org.coldis.library.persistence.lock.LockServiceComponent;
import org.coldis.library.service.installer.DataInstaller;
import org.coldis.library.service.installer.DataInstallerLock;
import org.coldis.library.service.installer.DataInstallerLockBehavior;
import org.coldis.library.service.installer.DataInstallerObjectOutcome;
import org.coldis.library.service.installer.DataInstallerObjectResult;
import org.coldis.library.service.installer.DataSetInstallationEvent;
import org.coldis.library.service.installer.DataSetInstallationStatus;
import org.coldis.library.service.installer.PersistenceDataInstallerLock;
import org.coldis.library.test.StartTestWithContainerExtension;
import org.coldis.library.test.TestHelper;
import org.coldis.library.test.TestWithContainer;
import org.coldis.library.test.service.ContainerTestHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.GenericContainer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;

/**
 * Data installer test.
 */
@TestWithContainer(reuse = true, stopDelay = ContainerTestHelper.CONTAINER_STOP_DELAY_SECONDS)
@ExtendWith(StartTestWithContainerExtension.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class DataInstallerTest extends ContainerTestHelper {

	/**
	 * Test data.
	 */
	public static final DataInstallerTestEntity[] NON_UPDATABLE_DATA = { new DataInstallerTestEntity(13, 23, "33"),
			new DataInstallerTestEntity(14, 24, "teste5\r\n	\r\n\"abc") };

	/**
	 * Test data.
	 */
	public static final DataInstallerTestEntity[] UPDATABLE_DATA = { new DataInstallerTestEntity(10, 20, "30"), new DataInstallerTestEntity(11, 21, "31"),
			new DataInstallerTestEntity(12, 22, "32") };

	/**
	 * Test data.
	 */
	public static final DataInstallerTestEntity[] ALL_DATA = ArrayUtils.addAll(DataInstallerTest.NON_UPDATABLE_DATA, DataInstallerTest.UPDATABLE_DATA);

	/**
	 * Credential values in the failing data set, which must never be logged.
	 */
	private static final List<String> CREDENTIAL_VALUES = List.of("plain-password-value", "header-token-value", "nested-secret-value",
			"listed-api-key-value");

	/**
	 * Non-credential values in the failing data set, which must stay in the log.
	 */
	private static final List<String> KEPT_VALUES = List.of("kept-name", "kept-label", "kept-provider");

	/**
	 * Test repository.
	 */
	@Autowired
	private DataInstallerTestRepository testRepository;

	/**
	 * Data installer.
	 */
	@Autowired
	private DataInstaller dataInstaller;

	/**
	 * Installation events.
	 */
	@Autowired
	private DataInstallerTestEventListener eventListener;

	/**
	 * Lock service.
	 */
	@Autowired
	private LockServiceComponent lockService;

	/**
	 * Data installer lock.
	 */
	@Autowired
	private DataInstallerLock dataInstallerLock;

	/**
	 * Application name (part of the installer lock keys).
	 */
	@Value("${spring.application.name}")
	private String applicationName;

	/**
	 * Cleans test data.
	 *
	 * @throws Exception If the test fails.
	 */
	@AfterEach
	public void clean() throws Exception {
		// Installations still running on the installer's pool (asynchronous data sets, background waits) end
		// before the data and events are cleared, so they do not leak into the next test.
		if (DataInstaller.THREAD_POOL instanceof final ThreadPoolExecutor installerPool) {
			Assertions.assertTrue(TestHelper.waitUntilValid(() -> (installerPool.getActiveCount() == 0) && installerPool.getQueue().isEmpty(), idle -> idle,
					TestHelper.LONG_WAIT, TestHelper.VERY_SHORT_WAIT), "installer pool idle");
		}
		this.deleteAllEntities();
		this.eventListener.clearAll();
		DataInstallerTestEventListener.setFailing(false);
		DataInstallerTestLock.setFailure(DataInstallerTestLock.Failure.NONE);
	}

	/**
	 * Deletes every test entity, in its own transaction.
	 */
	@Transactional
	private void deleteAllEntities() {
		this.testRepository.deleteAll();
	}

	/**
	 * Tests the auto installation. Runs first: every test deletes the data afterwards, so the data
	 * installed on startup is only there before any other test has run.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@Order(1)
	public void testAutoInstallation() throws Exception {
		// For each test object.
		for (final DataInstallerTestEntity testEntity : DataInstallerTest.ALL_DATA) {
			// Asserts that the object have been created.
			Assertions.assertTrue(TestHelper.waitUntilValid(
					() -> this.testRepository.findById(new DataInstallerTestEntityKey(testEntity.getProperty1(), testEntity.getProperty2())).orElse(null),
					data -> Objects.equals(testEntity, data), TestHelper.LONG_WAIT, TestHelper.SHORT_WAIT));
		}
	}

	/**
	 * Changes property 3 of a test entity, in its own transaction (AspectJ-woven, so it applies to this
	 * private method too; the repository save needs it).
	 *
	 * @param key   The entity key.
	 * @param value The new value.
	 */
	@Transactional
	private void changeProperty3(
			final DataInstallerTestEntityKey key,
			final String value) {
		final DataInstallerTestEntity entity = this.testRepository.findById(key).orElseThrow();
		entity.setProperty3(value);
		this.testRepository.save(entity);
	}

	/**
	 * A search path template ("{property1}/{property2}/by-key") is filled with the data object's
	 * values, and nothing is appended: an existing object is found, so a create-only data set keeps it
	 * (without the template, the search misses and the object is created again over it).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Search path template: a create-only data set keeps an object changed after installation")
	public void testSearchPathTemplate() throws Exception {
		final DataInstallerTestEntityKey key = new DataInstallerTestEntityKey(15, 25);
		this.dataInstaller.install("data-set-4-search-path-template.json");
		Assertions.assertTrue(TestHelper.waitUntilValid(() -> this.testRepository.findById(key).orElse(null),
				data -> (data != null) && "35".equals(data.getProperty3()), TestHelper.LONG_WAIT, TestHelper.SHORT_WAIT));

		// Changed after the installation: kept by the next one (reported as unchanged: create-only).
		this.changeProperty3(key, "changed");
		this.eventListener.clear("data-set-4-search-path-template.json");
		this.dataInstaller.install("data-set-4-search-path-template.json");
		Assertions.assertEquals("changed", this.testRepository.findById(key).orElseThrow().getProperty3());
		final DataInstallerObjectResult keptResult = this.eventListener.getEvents("data-set-4-search-path-template.json").get(0).objectResults().get(0);
		Assertions.assertEquals(DataInstallerObjectOutcome.UNCHANGED, keptResult.outcome());
		Assertions.assertEquals("The data set is create-only.", keptResult.message());
	}

	/**
	 * A search path template naming a property one data object does not have fails the whole data set:
	 * no object is created, not even the one before it that has the property (a search that always
	 * misses would create every object again over the existing ones), and the failure is logged. The
	 * data set also fails, the same way, on every automatic installation of this module (expected).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Search path template: a placeholder naming a missing property fails the data set, creating nothing")
	public void testSearchPathTemplateMissingProperty() throws Exception {
		final Logger installerLogger = (Logger) LoggerFactory.getLogger(DataInstaller.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		installerLogger.addAppender(appender);
		try {
			this.dataInstaller.install("data-set-5-search-path-template-missing-property.json");
			Assertions.assertTrue(appender.list.stream()
					.anyMatch(event -> Level.ERROR.equals(event.getLevel()) && (event.getThrowableProxy() != null)
							&& event.getThrowableProxy().getMessage().contains("'{missing}'")));
		}
		finally {
			installerLogger.detachAppender(appender);
		}
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(16, 26)).isEmpty());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(17, 27)).isEmpty());
	}

	/**
	 * Tests the single file installation.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	public void testSingleFileInstallation() throws Exception {
		// Cleans any auto-installed data.
		this.testRepository.deleteAll();
		// Installs only data-set-1.
		this.dataInstaller.install("data-set-1.json");
		// For each updatable test object (from data-set-1).
		for (final DataInstallerTestEntity testEntity : DataInstallerTest.UPDATABLE_DATA) {
			// Asserts that the object have been created.
			Assertions.assertTrue(TestHelper.waitUntilValid(
					() -> this.testRepository.findById(new DataInstallerTestEntityKey(testEntity.getProperty1(), testEntity.getProperty2())).orElse(null),
					data -> Objects.equals(testEntity, data), TestHelper.LONG_WAIT, TestHelper.SHORT_WAIT));
		}
		// For each non-updatable test object (from data-set-2).
		for (final DataInstallerTestEntity testEntity : DataInstallerTest.NON_UPDATABLE_DATA) {
			// Asserts that the object have not been created.
			Assertions.assertTrue(
					this.testRepository.findById(new DataInstallerTestEntityKey(testEntity.getProperty1(), testEntity.getProperty2())).isEmpty());
		}
	}

	/**
	 * Tests the multiple installations.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	public void testMultipleInstallation() throws Exception {
		// Installs data.
		this.dataInstaller.install();
		// For each test object.
		for (final DataInstallerTestEntity testEntity : DataInstallerTest.ALL_DATA) {
			// Asserts that the object have been created.
			Assertions.assertTrue(TestHelper.waitUntilValid(
					() -> this.testRepository.findById(new DataInstallerTestEntityKey(testEntity.getProperty1(), testEntity.getProperty2())).orElse(null),
					data -> Objects.equals(testEntity, data), TestHelper.LONG_WAIT, TestHelper.SHORT_WAIT));
		}

		// After the first installation.
		final LocalDateTime timeOfInstallation = DateTimeHelper.getCurrentLocalDateTime();

		// Installs data.
		this.dataInstaller.install();
		// For each updatable object.
		for (final DataInstallerTestEntity testEntity : DataInstallerTest.UPDATABLE_DATA) {
			// Asserts that the object have been created.
			Assertions.assertTrue(TestHelper.waitUntilValid(
					() -> this.testRepository.findById(new DataInstallerTestEntityKey(testEntity.getProperty1(), testEntity.getProperty2())).orElse(null),
					data -> Objects.equals(testEntity, data), TestHelper.LONG_WAIT, TestHelper.SHORT_WAIT));
			// Gets the persisted entity.
			final DataInstallerTestEntity persistedEntity = this.testRepository
					.findById(new DataInstallerTestEntityKey(testEntity.getProperty1(), testEntity.getProperty2())).orElseThrow();
			// Makes sure the created and updated date are different.
			Assertions.assertTrue(persistedEntity.getCreatedAt().isBefore(timeOfInstallation));
			Assertions.assertTrue(persistedEntity.getUpdatedAt().isAfter(timeOfInstallation));
		}
		// For each non-updatable object.
		for (final DataInstallerTestEntity testEntity : DataInstallerTest.NON_UPDATABLE_DATA) {
			// Asserts that the object have been created.
			Assertions.assertTrue(TestHelper.waitUntilValid(
					() -> this.testRepository.findById(new DataInstallerTestEntityKey(testEntity.getProperty1(), testEntity.getProperty2())).orElse(null),
					data -> Objects.equals(testEntity, data), TestHelper.LONG_WAIT, TestHelper.SHORT_WAIT));
			// Gets the persisted entity.
			final DataInstallerTestEntity persistedEntity = this.testRepository
					.findById(new DataInstallerTestEntityKey(testEntity.getProperty1(), testEntity.getProperty2())).orElseThrow();
			// Makes sure the created and updated date are different.
			Assertions.assertTrue(persistedEntity.getCreatedAt().isBefore(timeOfInstallation));
			Assertions.assertTrue(persistedEntity.getUpdatedAt().isBefore(timeOfInstallation));
		}
	}

	/**
	 * Gets the text a logging event prints: its message and the messages of its
	 * exception chain.
	 *
	 * @param  event Logging event.
	 * @return       The printed text.
	 */
	private String getPrintedText(
			final ILoggingEvent event) {
		final StringBuilder printedText = new StringBuilder(event.getFormattedMessage());
		IThrowableProxy throwable = event.getThrowableProxy();
		while (throwable != null) {
			printedText.append(" ").append(throwable.getMessage());
			throwable = throwable.getCause();
		}
		return printedText.toString();
	}

	/**
	 * Tests that a failed installation logs the data object with its credentials
	 * masked, including nested maps and lists.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	public void testFailedInstallationMasksCredentials() throws Exception {
		// Captures the installer logs, debug included.
		final Logger installerLogger = (Logger) LoggerFactory.getLogger(DataInstaller.class);
		final Level originalLevel = installerLogger.getLevel();
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		installerLogger.addAppender(appender);
		installerLogger.setLevel(Level.DEBUG);
		try {
			// Installs the data set whose operation does not exist.
			this.dataInstaller.install("data-set-3-credentials.json");
			// The creation failure is logged with the object, credentials masked.
			final List<ILoggingEvent> objectEvents = appender.list.stream()
					.filter(event -> event.getFormattedMessage().startsWith("Object '")).toList();
			Assertions.assertTrue(objectEvents.stream()
					.anyMatch(event -> Level.ERROR.equals(event.getLevel()) && event.getFormattedMessage().endsWith("' could not be created.")));
			Assertions.assertTrue(objectEvents.stream().anyMatch(event -> Level.DEBUG.equals(event.getLevel())));
			for (final ILoggingEvent event : objectEvents) {
				Assertions.assertTrue(event.getFormattedMessage().contains(DataInstaller.CREDENTIAL_MASK));
				for (final String keptValue : DataInstallerTest.KEPT_VALUES) {
					Assertions.assertTrue(event.getFormattedMessage().contains(keptValue), keptValue);
				}
			}
			// No credential is printed anywhere, exceptions included.
			for (final ILoggingEvent event : appender.list) {
				final String printedText = this.getPrintedText(event);
				for (final String credentialValue : DataInstallerTest.CREDENTIAL_VALUES) {
					Assertions.assertFalse(printedText.contains(credentialValue), printedText);
				}
			}
		}
		finally {
			installerLogger.setLevel(originalLevel);
			installerLogger.detachAppender(appender);
		}
	}

	/**
	 * JSON includes: "$include" merges included objects (one location or a list), a property written in
	 * the object replaces an included one, "${json:...}" replaces a whole string value by the included
	 * JSON (a string or a number here), included resources get their "${property:...}" resolved and may
	 * include others.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: objects merged, own properties win, values replaced, nested includes resolved")
	public void testJsonIncludes() throws Exception {
		this.dataInstaller.install("data-set-6-includes.json");
		for (final DataInstallerTestEntity expectedEntity : List.of(new DataInstallerTestEntity(18, 28, "included-33"),
				new DataInstallerTestEntity(19, 29, "own-value"), new DataInstallerTestEntity(20, 30, "nested"))) {
			Assertions.assertTrue(TestHelper.waitUntilValid(
					() -> this.testRepository.findById(new DataInstallerTestEntityKey(expectedEntity.getProperty1(), expectedEntity.getProperty2()))
							.orElse(null),
					data -> Objects.equals(expectedEntity, data), TestHelper.LONG_WAIT, TestHelper.SHORT_WAIT), expectedEntity.getProperty3());
		}
	}

	/**
	 * Installs a data set whose includes cannot be resolved, and asserts that the failure is logged with
	 * the expected reason and that not even its valid object is installed.
	 *
	 * @param  dataSetName    The data set name.
	 * @param  validObjectKey Key of the valid object in the data set (before the broken one).
	 * @param  expectedReason Part of the expected failure message.
	 * @return                The printed text of the failure.
	 * @throws Exception      If the test fails.
	 */
	private String assertIncludeFailure(
			final String dataSetName,
			final DataInstallerTestEntityKey validObjectKey,
			final String expectedReason) throws Exception {
		final Logger installerLogger = (Logger) LoggerFactory.getLogger(DataInstaller.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		installerLogger.addAppender(appender);
		final String failureText;
		try {
			this.dataInstaller.install(dataSetName);
			failureText = appender.list.stream()
					.filter(event -> Level.ERROR.equals(event.getLevel())
							&& event.getFormattedMessage().equals("Data set '" + dataSetName + "' not installed: its content could not be parsed or its includes resolved."))
					.map(this::getPrintedText).filter(printedText -> printedText.contains(expectedReason)).findFirst().orElse(null);
		}
		finally {
			installerLogger.detachAppender(appender);
		}
		Assertions.assertNotNull(failureText, expectedReason);
		Assertions.assertTrue(this.testRepository.findById(validObjectKey).isEmpty());
		return failureText;
	}

	/**
	 * Two includes defining the same property fail the data set.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: a property included twice fails the data set, installing nothing")
	public void testJsonIncludeDuplicateProperty() throws Exception {
		this.assertIncludeFailure("data-set-7-include-duplicate-property.json", new DataInstallerTestEntityKey(21, 31),
				"Property 'property1' is included twice");
	}

	/**
	 * A missing included resource fails the data set.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: a missing resource fails the data set, installing nothing")
	public void testJsonIncludeMissingResource() throws Exception {
		this.assertIncludeFailure("data-set-8-include-missing.json", new DataInstallerTestEntityKey(22, 32),
				"Included resource 'classpath:install/include/missing.json' does not exist.");
	}

	/**
	 * An include cycle fails the data set.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: a cycle fails the data set, installing nothing")
	public void testJsonIncludeCycle() throws Exception {
		this.assertIncludeFailure("data-set-9-include-cycle.json", new DataInstallerTestEntityKey(23, 33),
				"Include cycle: classpath:install/include/cycle-a.json -> classpath:install/include/cycle-b.json -> classpath:install/include/cycle-a.json.");
	}

	/**
	 * A JSON placeholder that is only part of a string fails the data set (rather than being installed as
	 * literal text).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: a placeholder inside a longer string fails the data set, installing nothing")
	public void testJsonIncludePartialPlaceholder() throws Exception {
		final String failureText = this.assertIncludeFailure("data-set-10-include-partial-placeholder.json", new DataInstallerTestEntityKey(24, 34),
				"placeholder must be the whole string value");
		// Only the placeholder is quoted, not the rest of the (resolved) string.
		Assertions.assertTrue(failureText.contains("('${json:classpath:install/include/number-30.json}')"), failureText);
		Assertions.assertFalse(failureText.contains("prefix"), failureText);
	}

	/**
	 * An "$include" of a resource that is not an object fails the data set.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: merging a non-object fails the data set, installing nothing")
	public void testJsonIncludeNotObject() throws Exception {
		this.assertIncludeFailure("data-set-11-include-not-object.json", new DataInstallerTestEntityKey(25, 35),
				"Included resource 'classpath:install/include/number-30.json' must hold a JSON object");
	}

	/**
	 * An "$include" that is neither a location nor a list of them fails the data set.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: a malformed '$include' value fails the data set, installing nothing")
	public void testJsonIncludeMalformedValue() throws Exception {
		this.assertIncludeFailure("data-set-12-include-malformed-value.json", new DataInstallerTestEntityKey(26, 36),
				"'$include' must be a resource location or a list of them.");
	}

	/**
	 * An included resource that is not valid JSON fails the data set.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: an included resource with invalid JSON fails the data set, installing nothing")
	public void testJsonIncludeInvalidJson() throws Exception {
		this.assertIncludeFailure("data-set-13-include-invalid-json.json", new DataInstallerTestEntityKey(27, 37),
				"Included resource 'classpath:install/include/invalid.json' is not valid JSON.");
	}

	/**
	 * A cycle through the same resource spelled two ways ("classpath:x" and "classpath:/x") is detected,
	 * failing the data set (rather than recursing until the stack overflows).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: a cycle through two spellings of one location fails the data set, installing nothing")
	public void testJsonIncludeCycleThroughSpellings() throws Exception {
		this.assertIncludeFailure("data-set-14-include-cycle-spellings.json", new DataInstallerTestEntityKey(28, 38),
				"Include cycle: classpath:install/include/cycle-c.json -> classpath:install/include/cycle-d.json -> classpath:/install/include/cycle-c.json.");
	}

	/**
	 * An ignored data set is skipped before its content is read: a broken include in it is not even
	 * resolved.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Ignored data set: skipped before its includes are resolved")
	public void testIgnoredDataSetIsNotResolved() throws Exception {
		final String dataSetName = "data-set-15-ignored-broken.json";
		final Object originalIgnoreData = ReflectionTestUtils.getField(this.dataInstaller, "ignoreData");
		final Logger installerLogger = (Logger) LoggerFactory.getLogger(DataInstaller.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		installerLogger.addAppender(appender);
		try {
			ReflectionTestUtils.setField(this.dataInstaller, "ignoreData", List.of("data-set-15-ignored-broken\\.json"));
			this.dataInstaller.install(dataSetName);
		}
		finally {
			installerLogger.detachAppender(appender);
			ReflectionTestUtils.setField(this.dataInstaller, "ignoreData", originalIgnoreData);
		}
		Assertions.assertTrue(appender.list.stream()
				.anyMatch(event -> event.getFormattedMessage().equals("Ignoring data installation for data set '" + dataSetName + "'.")));
		Assertions.assertTrue(appender.list.stream().noneMatch(event -> Level.ERROR.equals(event.getLevel())));
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(29, 39)).isEmpty());
	}

	/**
	 * Includes nested one level deeper than allowed fail the data set (install/include/depth/chain-1.json
	 * includes chain-2.json, and so on up to chain-33.json, which holds the object).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: nesting deeper than the limit fails the data set, installing nothing")
	public void testJsonIncludeDeeperThanLimit() throws Exception {
		this.assertIncludeFailure("data-set-16-include-depth-limit.json", new DataInstallerTestEntityKey(31, 41),
				"Includes are nested deeper than 32 levels");
	}

	/**
	 * Includes nested exactly as deep as allowed are resolved (from chain-2.json: 32 levels).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: nesting exactly at the limit is resolved")
	public void testJsonIncludeAtLimit() throws Exception {
		this.dataInstaller.install("data-set-17-include-depth-at-limit.json");
		final DataInstallerTestEntity expectedEntity = new DataInstallerTestEntity(30, 40, "deep");
		Assertions.assertTrue(TestHelper.waitUntilValid(() -> this.testRepository.findById(new DataInstallerTestEntityKey(30, 40)).orElse(null),
				data -> Objects.equals(expectedEntity, data), TestHelper.LONG_WAIT, TestHelper.SHORT_WAIT));
	}

	/**
	 * A data set without includes of its own is installed from its text even when "${resource:...}"
	 * inserts include markers into it: they stay literal text.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: markers inserted by other placeholders do not turn includes on")
	public void testInsertedIncludeMarkersStayLiteral() throws Exception {
		final String dataSetName = "data-set-18-inserted-include-markers.json";
		final Logger installerLogger = (Logger) LoggerFactory.getLogger(DataInstaller.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		installerLogger.addAppender(appender);
		try {
			this.dataInstaller.install(dataSetName);
		}
		finally {
			installerLogger.detachAppender(appender);
		}
		final DataInstallerTestEntity expectedEntity = new DataInstallerTestEntity(32, 42,
				"literal ${json:classpath:install/include/number-30.json} and $include text");
		Assertions.assertTrue(TestHelper.waitUntilValid(() -> this.testRepository.findById(new DataInstallerTestEntityKey(32, 42)).orElse(null),
				data -> Objects.equals(expectedEntity, data), TestHelper.LONG_WAIT, TestHelper.SHORT_WAIT));
		Assertions.assertTrue(appender.list.stream().noneMatch(event -> event.getFormattedMessage().contains("'" + dataSetName + "' not installed")));
	}

	/**
	 * Waits for, and gets, the only event of a data set since it was last cleared (installations waiting for
	 * another instance end in the background).
	 *
	 * @param  dataSetName The data set name.
	 * @return             The event.
	 * @throws Exception   If the test fails.
	 */
	private DataSetInstallationEvent getOnlyEvent(
			final String dataSetName) throws Exception {
		Assertions.assertTrue(TestHelper.waitUntilValid(() -> this.eventListener.getEvents(dataSetName), events -> !events.isEmpty(), TestHelper.LONG_WAIT,
				TestHelper.SHORT_WAIT), dataSetName);
		final List<DataSetInstallationEvent> events = this.eventListener.getEvents(dataSetName);
		Assertions.assertEquals(1, events.size(), events.toString());
		return events.get(0);
	}

	/**
	 * Installs a data set and gets its event.
	 *
	 * @param  dataSetName The data set name.
	 * @return             The installation event.
	 * @throws Exception   If the test fails.
	 */
	private DataSetInstallationEvent installAndGetEvent(
			final String dataSetName) throws Exception {
		this.eventListener.clear(dataSetName);
		this.dataInstaller.install(dataSetName);
		return this.getOnlyEvent(dataSetName);
	}

	/**
	 * With a version property, an existing object is updated only when the data set's version is newer: the
	 * same version keeps it (unchanged), an older one keeps it (outdated).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Versions: created, then kept when outdated or unchanged, updated when newer")
	public void testVersions() throws Exception {
		final String dataSetName = "data-set-19-versions.json";
		final DataInstallerTestEntityKey key = new DataInstallerTestEntityKey(40, 50);
		DataSetInstallationEvent event = this.installAndGetEvent(dataSetName);
		Assertions.assertEquals(DataSetInstallationStatus.INSTALLED, event.status());
		Assertions.assertEquals(DataInstallerObjectOutcome.CREATED, event.objectResults().get(0).outcome());
		Assertions.assertEquals("2", this.testRepository.findById(key).orElseThrow().getProperty3());

		// A newer version exists: kept.
		this.changeProperty3(key, "3");
		event = this.installAndGetEvent(dataSetName);
		Assertions.assertEquals(DataInstallerObjectOutcome.OUTDATED, event.objectResults().get(0).outcome());
		Assertions.assertEquals("3", event.objectResults().get(0).existingObject().get("property3"));
		Assertions.assertEquals("3", this.testRepository.findById(key).orElseThrow().getProperty3());

		// An older version exists: updated.
		this.changeProperty3(key, "1");
		event = this.installAndGetEvent(dataSetName);
		Assertions.assertEquals(DataInstallerObjectOutcome.UPDATED, event.objectResults().get(0).outcome());
		Assertions.assertEquals("2", this.testRepository.findById(key).orElseThrow().getProperty3());

		// The same version exists: unchanged.
		event = this.installAndGetEvent(dataSetName);
		Assertions.assertEquals(DataInstallerObjectOutcome.UNCHANGED, event.objectResults().get(0).outcome());
		Assertions.assertEquals(1, event.count(DataInstallerObjectOutcome.UNCHANGED));
	}

	/**
	 * With a version property, an object without a version fails (and is not created).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Versions: an object without a version fails")
	public void testVersionMissing() throws Exception {
		final DataSetInstallationEvent event = this.installAndGetEvent("data-set-20-version-missing.json");
		Assertions.assertEquals(DataSetInstallationStatus.INSTALLED, event.status());
		Assertions.assertEquals(DataInstallerObjectOutcome.FAILED, event.objectResults().get(0).outcome());
		Assertions.assertTrue(event.objectResults().get(0).message().contains("Version property 'property1x' must be a decimal number"),
				event.objectResults().get(0).message());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(41, 51)).isEmpty());
	}

	/**
	 * Runs an action while this thread's transaction holds an installer lock key (as another instance installing
	 * the data set would).
	 *
	 * @param  lockKey   The lock key.
	 * @param  action    The action.
	 * @throws Exception If the lock cannot be taken.
	 */
	@Transactional
	private void holdingLock(
			final String lockKey,
			final Runnable action) throws Exception {
		this.lockService.lockKeys(LockBehavior.WAIT_AND_LOCK, PersistenceDataInstallerLock.LOCK_NAMESPACE, List.of(lockKey));
		action.run();
	}

	/**
	 * Gets the installer lock key of a data set.
	 *
	 * @param  dataSetName The data set name.
	 * @return             The lock key.
	 */
	private String dataSetLockKey(
			final String dataSetName) {
		return PersistenceDataInstallerLock.getDataSetLockKey(this.applicationName, dataSetName);
	}

	/**
	 * When things happened while installing a data set whose lock another instance held.
	 *
	 * @param event             The installation event.
	 * @param installReturnedAt When the install call returned.
	 * @param releasingAt       When the other instance was about to release the lock (it held it until after this).
	 * @param eventReceivedAt   When the event was received.
	 */
	private record HeldInstallation(
			DataSetInstallationEvent event,
			long installReturnedAt,
			long releasingAt,
			long eventReceivedAt) {}

	/**
	 * Installs a data set while another thread holds a lock key; the other thread releases it only after the
	 * install call returned (or after a long time, if the call waits for the lock: the ordering assertions then
	 * fail).
	 *
	 * @param  lockKey     The lock key held by the other thread.
	 * @param  dataSetName The data set to install meanwhile.
	 * @return             When things happened.
	 * @throws Exception   If the test fails.
	 */
	private HeldInstallation installWhileHeldElsewhere(
			final String lockKey,
			final String dataSetName) throws Exception {
		final CountDownLatch lockHeld = new CountDownLatch(1);
		final CountDownLatch installReturned = new CountDownLatch(1);
		final AtomicLong releasingAt = new AtomicLong();
		final CompletableFuture<Void> otherInstance = CompletableFuture.runAsync(() -> {
			try {
				this.holdingLock(lockKey, () -> {
					lockHeld.countDown();
					try {
						installReturned.await(TestHelper.LONG_WAIT, TimeUnit.MILLISECONDS);
					}
					catch (final InterruptedException exception) {
						Thread.currentThread().interrupt();
					}
					releasingAt.set(System.nanoTime());
				});
			}
			catch (final Exception exception) {
				throw new IllegalStateException(exception);
			}
		});
		Assertions.assertTrue(lockHeld.await(30, TimeUnit.SECONDS));
		this.eventListener.clear(dataSetName);
		this.dataInstaller.install(dataSetName);
		final long installReturnedAt = System.nanoTime();
		installReturned.countDown();
		final DataSetInstallationEvent event = this.getOnlyEvent(dataSetName);
		otherInstance.get(30, TimeUnit.SECONDS);
		return new HeldInstallation(event, installReturnedAt, releasingAt.get(), this.eventListener.getReceivedAt(event));
	}

	/**
	 * Asserts that an install did not wait for the other instance on its own thread, and that the data set was
	 * installed (in the background) only after the other instance released the lock.
	 *
	 * @param installation When things happened.
	 */
	private void assertWaitedInBackground(
			final HeldInstallation installation) {
		Assertions.assertEquals(DataSetInstallationStatus.INSTALLED, installation.event().status());
		Assertions.assertTrue(installation.installReturnedAt() < installation.releasingAt(), "the install call waited for the other instance");
		Assertions.assertTrue(installation.eventReceivedAt() > installation.releasingAt(), "installed before the other instance released the lock");
	}

	/**
	 * By default, a data set whose lock another instance holds is skipped.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock: a data set locked by another instance is skipped by default")
	public void testLockSkip() throws Exception {
		final String dataSetName = "data-set-21-lock-skip.json";
		this.eventListener.clear(dataSetName);
		this.holdingLock(this.dataSetLockKey(dataSetName), () -> this.dataInstaller.install(dataSetName));
		final DataSetInstallationEvent event = this.getOnlyEvent(dataSetName);
		Assertions.assertEquals(DataSetInstallationStatus.SKIPPED_LOCKED, event.status());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(42, 52)).isEmpty());

		// Once the lock is released, it is installed.
		Assertions.assertEquals(DataSetInstallationStatus.INSTALLED, this.installAndGetEvent(dataSetName).status());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(42, 52)).isPresent());
	}

	/**
	 * A data set set to wait for its lock is installed once the other instance releases it: the install call returns
	 * at once, and the wait happens in the background.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock: a data set set to wait is installed after the other instance releases the lock")
	public void testLockWait() throws Exception {
		final String dataSetName = "data-set-22-lock-wait.json";
		this.assertWaitedInBackground(this.installWhileHeldElsewhere(this.dataSetLockKey(dataSetName), dataSetName));
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(43, 53)).isPresent());
	}

	/**
	 * A data set that fails as a whole (an include cannot be resolved) is reported as failed.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Event: a data set whose includes fail is reported as failed")
	public void testFailedDataSetEvent() throws Exception {
		final DataSetInstallationEvent event = this.installAndGetEvent("data-set-8-include-missing.json");
		Assertions.assertEquals(DataSetInstallationStatus.FAILED, event.status());
		Assertions.assertTrue(event.objectResults().isEmpty());
		Assertions.assertTrue(event.message().contains("does not exist"), event.message());
	}

	/**
	 * Creates (or replaces) a test entity, in its own transaction.
	 *
	 * @param entity The entity.
	 */
	@Transactional
	private void saveEntity(
			final DataInstallerTestEntity entity) {
		this.testRepository.save(entity);
	}

	/**
	 * Versions are compared as numbers (10 is newer than 9), and an existing object without a version is
	 * updated.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Versions: compared as numbers; an existing object without a version is updated")
	public void testVersionsCompareAsNumbers() throws Exception {
		final String dataSetName = "data-set-25-versions-multi-digit.json";
		final DataInstallerTestEntityKey key = new DataInstallerTestEntityKey(45, 55);
		Assertions.assertEquals(DataInstallerObjectOutcome.CREATED, this.installAndGetEvent(dataSetName).objectResults().get(0).outcome());

		this.changeProperty3(key, "9");
		Assertions.assertEquals(DataInstallerObjectOutcome.UPDATED, this.installAndGetEvent(dataSetName).objectResults().get(0).outcome());
		Assertions.assertEquals("10", this.testRepository.findById(key).orElseThrow().getProperty3());

		this.changeProperty3(key, "11");
		Assertions.assertEquals(DataInstallerObjectOutcome.OUTDATED, this.installAndGetEvent(dataSetName).objectResults().get(0).outcome());
		Assertions.assertEquals("11", this.testRepository.findById(key).orElseThrow().getProperty3());

		this.changeProperty3(key, null);
		Assertions.assertEquals(DataInstallerObjectOutcome.UPDATED, this.installAndGetEvent(dataSetName).objectResults().get(0).outcome());
		Assertions.assertEquals("10", this.testRepository.findById(key).orElseThrow().getProperty3());
	}

	/**
	 * A version that is not a decimal number fails the object, whether it exists or not, and leaves it as it
	 * is.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Versions: a non-decimal version fails the object, existing or not")
	public void testVersionNotANumber() throws Exception {
		final String dataSetName = "data-set-26-version-not-number.json";
		final DataInstallerTestEntityKey key = new DataInstallerTestEntityKey(48, 58);
		DataInstallerObjectResult result = this.installAndGetEvent(dataSetName).objectResults().get(0);
		Assertions.assertEquals(DataInstallerObjectOutcome.FAILED, result.outcome());
		Assertions.assertTrue(result.message().contains("must be a decimal number"), result.message());
		Assertions.assertTrue(this.testRepository.findById(key).isEmpty());

		this.saveEntity(new DataInstallerTestEntity(48, 58, "1"));
		result = this.installAndGetEvent(dataSetName).objectResults().get(0);
		Assertions.assertEquals(DataInstallerObjectOutcome.FAILED, result.outcome());
		Assertions.assertEquals("1", this.testRepository.findById(key).orElseThrow().getProperty3());
	}

	/**
	 * The default lock waits (in the background) while another instance installs other content of the data set,
	 * then installs it.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock (default): waits while another instance installs other content of the data set")
	public void testDefaultLockWaitsForOtherContent() throws Exception {
		final String dataSetName = "data-set-23-default-lock.json";
		this.assertWaitedInBackground(this.installWhileHeldElsewhere(this.dataSetLockKey(dataSetName), dataSetName));
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(46, 56)).isPresent());
	}

	/**
	 * The default lock skips a data set while another instance installs the same content of it.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock (default): skips while another instance installs the same content")
	public void testDefaultLockSkipsSameContent() throws Exception {
		final String dataSetName = "data-set-23-default-lock.json";
		final String contentHash = this.installAndGetEvent(dataSetName).contentHash();
		Assertions.assertNotNull(contentHash);
		this.clean();
		this.holdingLock(PersistenceDataInstallerLock.getContentLockKey(this.applicationName, dataSetName, contentHash),
				() -> this.dataInstaller.install(dataSetName));
		Assertions.assertEquals(DataSetInstallationStatus.SKIPPED_LOCKED, this.getOnlyEvent(dataSetName).status());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(46, 56)).isEmpty());
	}

	/**
	 * A data set with no lock is installed even while another instance holds its lock.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock: NONE installs even while the data set is locked elsewhere")
	public void testLockNone() throws Exception {
		final String dataSetName = "data-set-24-lock-none.json";
		this.eventListener.clear(dataSetName);
		this.holdingLock(this.dataSetLockKey(dataSetName), () -> {
			this.dataInstaller.install(dataSetName);
			// Installed on this thread while the lock is still held (not deferred until it is released).
			Assertions.assertEquals(1, this.eventListener.getEvents(dataSetName).size(), "the installation waited for the lock");
			Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(47, 57)).isPresent());
		});
		Assertions.assertEquals(DataSetInstallationStatus.INSTALLED, this.getOnlyEvent(dataSetName).status());
	}

	/**
	 * Installation events carry objects with credentials masked.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Event: objects have their credentials masked")
	public void testEventMasksCredentials() throws Exception {
		final DataSetInstallationEvent event = this.installAndGetEvent("data-set-3-credentials.json");
		Assertions.assertFalse(event.objectResults().isEmpty());
		final String eventText = event.objectResults().toString();
		Assertions.assertTrue(eventText.contains(DataInstaller.CREDENTIAL_MASK), eventText);
		for (final String credentialValue : DataInstallerTest.CREDENTIAL_VALUES) {
			Assertions.assertFalse(eventText.contains(credentialValue), credentialValue);
		}
		for (final String keptValue : DataInstallerTest.KEPT_VALUES) {
			Assertions.assertTrue(eventText.contains(keptValue), keptValue);
		}
	}

	/**
	 * A listener that throws does not affect the installation.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Event: a failing listener does not affect the installation")
	public void testFailingListener() throws Exception {
		final String dataSetName = "data-set-24-lock-none.json";
		final Logger installerLogger = (Logger) LoggerFactory.getLogger(DataInstaller.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		installerLogger.addAppender(appender);
		DataInstallerTestEventListener.setFailing(true);
		try {
			this.installAndGetEvent(dataSetName);
		}
		finally {
			DataInstallerTestEventListener.setFailing(false);
			installerLogger.detachAppender(appender);
		}
		// The failure was contained by the installer (not by the endpoint's catch-all).
		Assertions.assertTrue(appender.list.stream().anyMatch(event -> Level.ERROR.equals(event.getLevel())
				&& event.getFormattedMessage().equals("A listener of the installation of data set '" + dataSetName + "' failed.")));
		Assertions.assertTrue(appender.list.stream().noneMatch(event -> event.getFormattedMessage().startsWith("Data could not be installed")));
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(47, 57)).isPresent());
	}

	/**
	 * A data set without includes whose placeholders cannot be resolved is reported as failed (and the other
	 * data sets are still installed).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Event: a data set whose placeholders cannot be resolved is reported as failed")
	public void testUnreadableDataSetEvent() throws Exception {
		final DataSetInstallationEvent event = this.installAndGetEvent("data-set-27-missing-property.json");
		Assertions.assertEquals(DataSetInstallationStatus.FAILED, event.status());
		Assertions.assertNull(event.contentHash());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(49, 59)).isEmpty());
	}

	/**
	 * Installing every data set goes on after one that cannot be read.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Installation goes on after a data set that cannot be read")
	public void testInstallationContinuesAfterUnreadableDataSet() throws Exception {
		this.dataInstaller.install();
		Assertions.assertEquals(DataSetInstallationStatus.FAILED, this.getOnlyEvent("data-set-27-missing-property.json").status());
		// Data sets sorted after it are installed.
		Assertions.assertEquals(DataSetInstallationStatus.INSTALLED, this.getOnlyEvent("data-set-4-search-path-template.json").status());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(15, 25)).isPresent());
		// Waits for the asynchronous data sets, so they don't end after this test's cleanup.
		this.getOnlyEvent("data-set-2.json");
		this.getOnlyEvent("data-set-28-async-default-lock.json");
	}

	/**
	 * A data set whose lock cannot be taken is reported as failed and not installed.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock: a lock that cannot be taken fails the data set, installing nothing")
	public void testLockFailure() throws Exception {
		DataInstallerTestLock.setFailure(DataInstallerTestLock.Failure.BEFORE_INSTALLATION);
		final DataSetInstallationEvent event = this.installAndGetEvent("data-set-23-default-lock.json");
		DataInstallerTestLock.setFailure(DataInstallerTestLock.Failure.NONE);
		Assertions.assertEquals(DataSetInstallationStatus.FAILED, event.status());
		Assertions.assertTrue(event.message().contains("Lock failure (test)."), event.message());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(46, 56)).isEmpty());
	}

	/**
	 * An asynchronous data set is installed under the default lock (on the installer's pool).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock (default): an asynchronous data set is installed")
	public void testAsynchronousDataSetWithLock() throws Exception {
		Assertions.assertEquals(DataSetInstallationStatus.INSTALLED, this.installAndGetEvent("data-set-28-async-default-lock.json").status());
		Assertions.assertTrue(TestHelper.waitUntilValid(() -> this.testRepository.findById(new DataInstallerTestEntityKey(50, 60)).orElse(null),
				Objects::nonNull, TestHelper.LONG_WAIT, TestHelper.SHORT_WAIT));
	}

	/**
	 * WAIT never skips: while another instance holds the same content's lock, a WAIT data set is installed (it
	 * only takes the data set lock).
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock: WAIT does not skip while the same content is locked elsewhere")
	public void testWaitDoesNotSkipSameContent() throws Exception {
		final String dataSetName = "data-set-22-lock-wait.json";
		final String contentHash = this.installAndGetEvent(dataSetName).contentHash();
		this.clean();
		this.holdingLock(PersistenceDataInstallerLock.getContentLockKey(this.applicationName, dataSetName, contentHash), () -> {
			this.dataInstaller.install(dataSetName);
			Assertions.assertEquals(1, this.eventListener.getEvents(dataSetName).size());
		});
		Assertions.assertEquals(DataSetInstallationStatus.INSTALLED, this.getOnlyEvent(dataSetName).status());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(43, 53)).isPresent());
	}

	/**
	 * A lock transaction that fails to commit after the data set was installed keeps the objects' outcomes in the
	 * event.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock: a lock that cannot be released after installing keeps the objects' outcomes")
	public void testLockReleaseFailureKeepsOutcomes() throws Exception {
		DataInstallerTestLock.setFailure(DataInstallerTestLock.Failure.AFTER_INSTALLATION);
		final DataSetInstallationEvent event = this.installAndGetEvent("data-set-23-default-lock.json");
		DataInstallerTestLock.setFailure(DataInstallerTestLock.Failure.NONE);
		Assertions.assertEquals(DataSetInstallationStatus.INSTALLED, event.status());
		Assertions.assertEquals(DataInstallerObjectOutcome.CREATED, event.objectResults().get(0).outcome());
		Assertions.assertTrue(event.message().startsWith("Installed, but the lock could not be released"), event.message());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(46, 56)).isPresent());
	}

	/**
	 * A data set busy with other content whose background wait the installer's pool rejects is reported as
	 * failed.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock: a background wait the pool rejects fails the data set")
	public void testDeferredInstallationRejected() throws Exception {
		final String dataSetName = "data-set-23-default-lock.json";
		final ExecutorService originalPool = DataInstaller.THREAD_POOL;
		final ExecutorService rejectingPool = Executors.newSingleThreadExecutor();
		rejectingPool.shutdown();
		DataInstaller.THREAD_POOL = rejectingPool;
		try {
			this.holdingLock(this.dataSetLockKey(dataSetName), () -> {
				this.dataInstaller.install(dataSetName);
				final List<DataSetInstallationEvent> events = this.eventListener.getEvents(dataSetName);
				Assertions.assertEquals(1, events.size());
				Assertions.assertEquals(DataSetInstallationStatus.FAILED, events.get(0).status());
				// Failed because the pool rejected the background wait (not, say, the lock).
				Assertions.assertTrue(events.get(0).message().contains("rejected"), events.get(0).message());
			});
		}
		finally {
			DataInstaller.THREAD_POOL = originalPool;
		}
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(46, 56)).isEmpty());
	}

	/**
	 * An existing object whose version is not a decimal number fails the object, and is kept as it is.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Versions: an existing object with a non-decimal version fails the object")
	public void testExistingVersionNotANumber() throws Exception {
		final DataInstallerTestEntityKey key = new DataInstallerTestEntityKey(45, 55);
		this.saveEntity(new DataInstallerTestEntity(45, 55, "abc"));
		final DataInstallerObjectResult result = this.installAndGetEvent("data-set-25-versions-multi-digit.json").objectResults().get(0);
		Assertions.assertEquals(DataInstallerObjectOutcome.FAILED, result.outcome());
		Assertions.assertTrue(result.message().contains("Existing version 'property3' must be a decimal number"), result.message());
		Assertions.assertEquals("abc", this.testRepository.findById(key).orElseThrow().getProperty3());
	}

	/**
	 * With the persistence lock service, the auto-configuration registers the persistence lock.
	 */
	@Test
	@DisplayName("Lock: auto-configured with the persistence lock service")
	public void testLockAutoConfigured() {
		Assertions.assertTrue(this.dataInstallerLock instanceof DataInstallerTestLock);
		Assertions.assertTrue(((DataInstallerTestLock) this.dataInstallerLock).getDelegate() instanceof PersistenceDataInstallerLock);
	}

	/**
	 * Versions are compared as decimal numbers, not dotted versions: 1.10 is newer than 1.09, equal to 1.1, and
	 * older than 1.9.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Versions: fractional versions compare as decimals, not dotted versions")
	public void testFractionalVersions() throws Exception {
		final String dataSetName = "data-set-29-versions-fractional.json";
		final DataInstallerTestEntityKey key = new DataInstallerTestEntityKey(51, 61);
		this.saveEntity(new DataInstallerTestEntity(51, 61, "1.09"));
		Assertions.assertEquals(DataInstallerObjectOutcome.UPDATED, this.installAndGetEvent(dataSetName).objectResults().get(0).outcome());
		Assertions.assertEquals("1.10", this.testRepository.findById(key).orElseThrow().getProperty3());

		this.changeProperty3(key, "1.1");
		Assertions.assertEquals(DataInstallerObjectOutcome.UNCHANGED, this.installAndGetEvent(dataSetName).objectResults().get(0).outcome());

		this.changeProperty3(key, "1.9");
		Assertions.assertEquals(DataInstallerObjectOutcome.OUTDATED, this.installAndGetEvent(dataSetName).objectResults().get(0).outcome());
		Assertions.assertEquals("1.9", this.testRepository.findById(key).orElseThrow().getProperty3());
	}

	/**
	 * A data set without its own lock behavior follows the application-wide default
	 * (org.coldis.configuration.data-installer-lock): with NONE, it is installed on the calling thread while its lock
	 * is held elsewhere.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("Lock: the application-wide default (NONE) applies to data sets without their own behavior")
	public void testDefaultLockSettingFollowed() throws Exception {
		final String dataSetName = "data-set-23-default-lock.json";
		final Object originalDefault = ReflectionTestUtils.getField(this.dataInstaller, "defaultLockBehavior");
		ReflectionTestUtils.setField(this.dataInstaller, "defaultLockBehavior", DataInstallerLockBehavior.NONE);
		try {
			this.holdingLock(this.dataSetLockKey(dataSetName), () -> {
				this.dataInstaller.install(dataSetName);
				Assertions.assertEquals(1, this.eventListener.getEvents(dataSetName).size(), "the installation waited for the lock");
			});
		}
		finally {
			ReflectionTestUtils.setField(this.dataInstaller, "defaultLockBehavior", originalDefault);
		}
		Assertions.assertEquals(DataSetInstallationStatus.INSTALLED, this.getOnlyEvent(dataSetName).status());
		Assertions.assertTrue(this.testRepository.findById(new DataInstallerTestEntityKey(46, 56)).isPresent());
	}
}

