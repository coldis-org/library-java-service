package org.coldis.library.test.service.installer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import org.apache.commons.lang3.ArrayUtils;
import org.coldis.library.helper.DateTimeHelper;
import org.coldis.library.service.installer.DataInstaller;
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
	 * Cleans test data.
	 *
	 * @throws Exception If the test fails.
	 */
	@AfterEach
	@Transactional
	public void clean() throws Exception {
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

		// Changed after the installation: kept by the next one.
		this.changeProperty3(key, "changed");
		this.dataInstaller.install("data-set-4-search-path-template.json");
		Assertions.assertEquals("changed", this.testRepository.findById(key).orElseThrow().getProperty3());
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
	 * Folder of the generated include chain (the data sets point at it through
	 * "file:${java.io.tmpdir}/...").
	 */
	private static final Path INCLUDE_CHAIN_DIRECTORY = Path.of(System.getProperty("java.io.tmpdir"), "coldis-data-installer-include-depth");

	/**
	 * Length of the generated include chain: chain-1.json includes chain-2.json, and so on, and the last
	 * one holds the object. Including chain-2.json nests the maximum allowed; chain-1.json, one more.
	 */
	private static final int INCLUDE_CHAIN_LENGTH = 33;

	/**
	 * Writes the include chain (generated, rather than 33 fixture files).
	 *
	 * @throws IOException If the chain cannot be written.
	 */
	private void writeIncludeChain() throws IOException {
		Files.createDirectories(DataInstallerTest.INCLUDE_CHAIN_DIRECTORY);
		for (int level = 1; level <= DataInstallerTest.INCLUDE_CHAIN_LENGTH; level++) {
			final String content = (level < DataInstallerTest.INCLUDE_CHAIN_LENGTH)
					? "{ \"$include\": \"file:" + DataInstallerTest.INCLUDE_CHAIN_DIRECTORY.resolve("chain-" + (level + 1) + ".json") + "\" }"
					: "{ \"property1\": 30, \"property2\": 40, \"property3\": \"deep\" }";
			Files.writeString(DataInstallerTest.INCLUDE_CHAIN_DIRECTORY.resolve("chain-" + level + ".json"), content);
		}
	}

	/**
	 * Includes nested one level deeper than allowed fail the data set.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: nesting deeper than the limit fails the data set, installing nothing")
	public void testJsonIncludeDeeperThanLimit() throws Exception {
		this.writeIncludeChain();
		this.assertIncludeFailure("data-set-16-include-depth-limit.json", new DataInstallerTestEntityKey(31, 41),
				"Includes are nested deeper than 32 levels");
	}

	/**
	 * Includes nested exactly as deep as allowed are resolved.
	 *
	 * @throws Exception If the test fails.
	 */
	@Test
	@DisplayName("JSON includes: nesting exactly at the limit is resolved")
	public void testJsonIncludeAtLimit() throws Exception {
		this.writeIncludeChain();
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
}
