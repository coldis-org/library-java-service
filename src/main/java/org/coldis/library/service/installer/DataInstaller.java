package org.coldis.library.service.installer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;
import org.coldis.library.model.view.ModelView;
import org.coldis.library.serialization.ObjectMapperHelper;
import org.coldis.library.service.client.GenericRestServiceClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ApplicationListener;
import org.springframework.context.EmbeddedValueResolverAware;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.util.StreamUtils;
import org.springframework.util.StringValueResolver;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Data installer.
 */
@RestController
@RequestMapping(path = "${org.coldis.configuration.data-installer}")
@ConditionalOnProperty(
		name = "org.coldis.configuration.data-installer-enabled",
		havingValue = "true",
		matchIfMissing = true
)
public class DataInstaller implements ApplicationListener<ApplicationReadyEvent>, EmbeddedValueResolverAware {

	/**
	 * Placeholder in a search operation path template ("{property}"): replaced with that property of
	 * the data object.
	 */
	private static final Pattern SEARCH_PATH_PLACEHOLDER = Pattern.compile("\\{([^{}/]+)\\}");


	/**
	 * Logger.
	 */
	private static final Logger LOGGER = LoggerFactory.getLogger(DataInstaller.class);

	/**
	 * Resource pattern.
	 */
	private static final String RESOURCE_PATTERN = "\\$\\{resource:([^\\}]*)\\}";

	/**
	 * Resource pattern.
	 */
	private static final String PROPERTY_PATTERN = "\\$\\{property:([^\\}]*)\\}";

	/**
	 * Mask that replaces credential values in logged data objects.
	 */
	public static final String CREDENTIAL_MASK = "******";

	/**
	 * Pattern (case-insensitive, matched anywhere in the key) for data object keys
	 * whose values are credentials and must never be logged.
	 */
	private static final Pattern CREDENTIAL_KEY_PATTERN = Pattern.compile(
			"password|secret|token|credential|api[-_]?key|private[-_]?key|authorization", Pattern.CASE_INSENSITIVE);

	/**
	 * Rule thread pool.
	 */
	public static ExecutorService THREAD_POOL = Executors.newFixedThreadPool(1);

	/**
	 * Value resolver.
	 */
	private StringValueResolver valueResolver;

	/**
	 * Data to be installed.
	 */
	@Value(value = "classpath*:${org.coldis.configuration.data-installer}/*")
	private String data;

	/**
	 * Data not to be installed.
	 */
	@Value(value = "#{'${org.coldis.configuration.data-installer-ignore}'.split(',')}")
	private List<String> ignoreData;

	/**
	 * Bean factory.
	 */
	@Autowired
	private BeanFactory beans;

	/**
	 * Resource pattern resolver.
	 */
	@Autowired
	private ResourcePatternResolver resourcePatternResolver;

	/**
	 * Object mapper.
	 */
	@Autowired
	private ObjectMapper objectMapper;

	/**
	 * Event publisher (data set installation events).
	 */
	@Autowired
	private ApplicationEventPublisher eventPublisher;

	/**
	 * Lock that keeps instances from installing the same data set at the same time (absent without
	 * persistence: no lock).
	 */
	@Autowired
	private ObjectProvider<DataInstallerLock> dataInstallerLock;

	/**
	 * What to do, by default, about other instances installing the same data set.
	 */
	@Value("${org.coldis.configuration.data-installer-lock:SKIP_SAME_CONTENT}")
	private DataInstallerLockBehavior defaultLockBehavior;

	/**
	 * @see org.springframework.context.EmbeddedValueResolverAware#
	 *      setEmbeddedValueResolver(org.springframework.util.StringValueResolver)
	 */
	@Override
	public void setEmbeddedValueResolver(
			final StringValueResolver resolver) {
		this.valueResolver = resolver;
	}

	/**
	 * Sets the thread pool size.
	 *
	 * @param parallelism  Parallelism (activates work stealing pool).
	 * @param corePoolSize Core pool size (activates blocking thread pool).
	 * @param maxPoolSize  Max pool size.
	 * @param queueSize    Queue size.
	 * @param keepAlive    Keep alive.
	 */
	@Autowired
	private void setThreadPoolSize(
			@Value("${org.coldis.library.spring.data-installer.thread.pool.core-size:3}")
			final Integer corePoolSize,
			@Value("${org.coldis.library.spring.data-installer.thread.pool.max-size:5}")
			final Integer maxPoolSize,
			@Value("${org.coldis.library.spring.data-installer.thread.pool.queue-size:1024}")
			final Integer queueSize,
			@Value("${org.coldis.library.spring.data-installer.thread.pool.keep-alive:37}")
			final Integer keepAlive) {
		final ThreadPoolExecutor threadPoolExecutor = new ThreadPoolExecutor(corePoolSize, maxPoolSize, keepAlive, TimeUnit.SECONDS,
				new ArrayBlockingQueue<>(queueSize, true));
		threadPoolExecutor.allowCoreThreadTimeOut(true);
		DataInstaller.THREAD_POOL = threadPoolExecutor;
	}

	/**
	 * Gets the service operation URL with a single address: the first of multiple addresses (as
	 * "http://a,http://b,/path") followed by the path.
	 *
	 * @param  serviceOperationUrl Service operation URL, possibly with multiple addresses.
	 * @return                     The service operation URL with a single address.
	 */
	private String getActualServiceOperationUrl(
			final String serviceOperationUrl) {
		final String[] splitServiceOperationUrl = serviceOperationUrl.split(",");
		return (splitServiceOperationUrl.length > 1) ? splitServiceOperationUrl[0] + splitServiceOperationUrl[splitServiceOperationUrl.length - 1]
				: splitServiceOperationUrl[0];
	}

	/**
	 * Appends the search properties to the search operation URL, as path segments or as query
	 * parameters (by the search strategy).
	 *
	 * @param  resolvedSearchBaseUrl     Search operation URL, resolved, before the search properties.
	 * @param  searchStrategy            Search strategy.
	 * @param  searchProperties          Search properties.
	 * @param  dataObject                Data object.
	 * @return                           The search operation URL with the search properties.
	 */
	private String appendSearchProperties(
			final String resolvedSearchBaseUrl,
			final DataInstallerSearchStrategy searchStrategy,
			final String[] searchProperties,
			final Map<String, Object> dataObject) {

		// Service operation URL.
		final StringBuffer searchOperationUrl = new StringBuffer(resolvedSearchBaseUrl);
		// If the search uses parameter strategy.
		if (DataInstallerSearchStrategy.PARAMETER.equals(searchStrategy)) {
			// Appends the search context.
			searchOperationUrl.append("?");
		}
		// For each property.
		for (final String searchProperty : searchProperties) {
			// Adds the current field to the parameters string.
			// Depending on the search strategy.
			switch (searchStrategy) {
				// For path strategy.
				case PATH:
					// Adds the property to the URL.
					searchOperationUrl.append("/");
					searchOperationUrl.append(dataObject.get(searchProperty));
					break;
				// For query parameter strategy.
				case PARAMETER:
					// Adds the property to the URL.
					searchOperationUrl.append(searchProperty + "=" + dataObject.get(searchProperty) + "&");
					break;
			}
		}
		// Returns the search operation URL.
		return searchOperationUrl.toString();
	}

	/**
	 * Gets the value of a search path placeholder: the data object's property. A placeholder naming a
	 * property the data object does not have (or has as null) fails the data set (a search that always
	 * misses would create every object again over the existing ones).
	 *
	 * @param  propertyName Property named by the placeholder.
	 * @param  dataObject   Data object.
	 * @return              The property value.
	 */
	private String getSearchPathValue(
			final String propertyName,
			final Map<String, Object> dataObject) {
		if (dataObject.get(propertyName) == null) {
			throw new IllegalArgumentException(
					"Search operation path placeholder '{" + propertyName + "}' names no property (or a null one) of the data object.");
		}
		return Objects.toString(dataObject.get(propertyName));
	}

	/**
	 * Gets the search operation URL. A search operation path with placeholders ("{property}", e.g.
	 * "{code}/code") is a template: each placeholder is replaced with that property of the data object,
	 * and the search properties are not appended. Otherwise, the search properties are appended to the
	 * URL (with the search operation path, if any), as path segments or as query parameters (by the
	 * search strategy). Only the search operation path can be a template, never the service URL.
	 *
	 * @param  serviceOperationBaseUrl Service operation base URL.
	 * @param  searchOperationPath     Search operation path (empty for none).
	 * @param  searchStrategy          Search strategy.
	 * @param  searchProperties        Search properties.
	 * @param  dataObject              Data object.
	 * @return                         The search operation URL.
	 */
	private String getSearchOperationUrl(
			final String serviceOperationBaseUrl,
			final String searchOperationPath,
			final DataInstallerSearchStrategy searchStrategy,
			final String[] searchProperties,
			final Map<String, Object> dataObject) {
		final String actualSearchOperationPath = Objects.toString(searchOperationPath, "");
		final Matcher searchPathPlaceholder = DataInstaller.SEARCH_PATH_PLACEHOLDER.matcher(actualSearchOperationPath);
		final String searchOperationUrl;
		// Template: the placeholders are filled, nothing is appended.
		if (searchPathPlaceholder.find()) {
			searchOperationUrl = this.getActualServiceOperationUrl(serviceOperationBaseUrl) + "/"
					+ searchPathPlaceholder.replaceAll(placeholder -> Matcher.quoteReplacement(this.getSearchPathValue(placeholder.group(1), dataObject)));
		}
		// Otherwise, the search properties are appended.
		else {
			final String unresolvedSearchBaseUrl = serviceOperationBaseUrl
					+ (StringUtils.isBlank(actualSearchOperationPath) ? "" : "/" + actualSearchOperationPath);
			searchOperationUrl = this.appendSearchProperties(this.getActualServiceOperationUrl(unresolvedSearchBaseUrl), searchStrategy,
					searchProperties, dataObject);
		}
		return searchOperationUrl;
	}

	/**
	 * Gets resource content.
	 *
	 * @param  resourceLocation Resource location.
	 * @return                  The resource content.
	 */
	private String getResourceContent(
			final String resourceLocation) {
		// Resource content.
		String resourceContent = "";
		// Tries to get the resource content.
		try {
			// Tries to get the resource content.
			resourceContent = StreamUtils.copyToString(this.resourcePatternResolver.getResource(resourceLocation).getInputStream(), Charset.forName("UTF-8"));
			// Escapes the content and regular expression group reference.
			resourceContent = StringEscapeUtils.escapeJava(StringEscapeUtils.escapeJava(resourceContent));
			resourceContent = resourceContent.replace("$", "\\$");
		}
		// If the resource content cannot be retrieved.
		catch (final Exception exception) {
			// Logs it.
			DataInstaller.LOGGER.error("Resource content could not be retrieved for '" + resourceLocation + "'.", exception);
		}
		// Returns the resource content.
		return resourceContent;
	}

	/**
	 * Gets the REST service client.
	 *
	 * @param  name Service client bean name.
	 * @return      The REST service client.
	 */
	private GenericRestServiceClient getGenericRestServiceClient(
			final String name) {
		return StringUtils.isEmpty(name) ? this.beans.getBean("restServiceClient", GenericRestServiceClient.class)
				: this.beans.getBean(name, GenericRestServiceClient.class);
	}

	/**
	 * Masks credentials in a data object, recursively. Every value (including
	 * nested maps and lists) whose key looks like a credential (see
	 * {@link #CREDENTIAL_KEY_PATTERN}) is replaced by {@link #CREDENTIAL_MASK}.
	 * Other values are kept, so the log still tells which object it is. The
	 * original object is not changed.
	 *
	 * @param  value Value (map, collection, array or plain value).
	 * @return       A copy of the value with credentials masked.
	 */
	private static Object maskCredentials(
			final Object value) {
		Object maskedValue = value;
		// If the value is a map, masks credential keys and goes into the other values.
		if (value instanceof Map) {
			final Map<Object, Object> maskedMap = new LinkedHashMap<>();
			for (final Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
				final boolean credentialKey = (entry.getKey() != null) && DataInstaller.CREDENTIAL_KEY_PATTERN.matcher(entry.getKey().toString()).find();
				maskedMap.put(entry.getKey(), credentialKey ? (entry.getValue() == null ? null : DataInstaller.CREDENTIAL_MASK)
						: DataInstaller.maskCredentials(entry.getValue()));
			}
			maskedValue = maskedMap;
		}
		// If the value is a collection, masks each item.
		else if (value instanceof Collection) {
			final List<Object> maskedList = new ArrayList<>();
			for (final Object item : (Collection<?>) value) {
				maskedList.add(DataInstaller.maskCredentials(item));
			}
			maskedValue = maskedList;
		}
		// If the value is an object array, masks each item.
		else if (value instanceof Object[]) {
			final List<Object> maskedList = new ArrayList<>();
			for (final Object item : (Object[]) value) {
				maskedList.add(DataInstaller.maskCredentials(item));
			}
			maskedValue = maskedList;
		}
		return maskedValue;
	}

	/**
	 * Serializes a data object for logging, with its credentials masked.
	 *
	 * @param  dataObject Data object.
	 * @return            The serialized data object, safe to log.
	 */
	private String serializeForLog(
			final Map<String, Object> dataObject) {
		return ObjectMapperHelper.serialize(this.objectMapper, DataInstaller.maskCredentials(dataObject), ModelView.Public.class, true);
	}

	/**
	 * Masks the credentials of an object for the installation event.
	 *
	 * @param  object The object (may be <code>null</code>).
	 * @return        The masked object.
	 */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> maskForEvent(
			final Map<String, Object> object) {
		return (object == null ? null : (Map<String, Object>) DataInstaller.maskCredentials(object));
	}

	/**
	 * Reads a version.
	 *
	 * @param  version     The version value.
	 * @param  description What the value is, for the error message.
	 * @return             The version.
	 */
	private static BigDecimal readVersion(
			final Object version,
			final String description) {
		try {
			if (!(version instanceof Number) && !(version instanceof String)) {
				throw new NumberFormatException();
			}
			return new BigDecimal(version.toString().trim());
		}
		catch (final NumberFormatException exception) {
			throw new IllegalArgumentException(description + " must be a decimal number, but is '" + version + "'.", exception);
		}
	}

	/**
	 * Decides, by version, whether an existing object is updated.
	 *
	 * @param  versionProperty The version property (<code>null</code> when the data set has no versions).
	 * @param  dataVersion     The data object's version (<code>null</code> when the data set has no versions).
	 * @param  existingObject  The existing object.
	 * @return                 {@link DataInstallerObjectOutcome#UPDATED} to update it,
	 *                         {@link DataInstallerObjectOutcome#UNCHANGED} or {@link DataInstallerObjectOutcome#OUTDATED}
	 *                         to keep it.
	 */
	private DataInstallerObjectOutcome decideUpdateByVersion(
			final String versionProperty,
			final BigDecimal dataVersion,
			final Map<String, Object> existingObject) {
		DataInstallerObjectOutcome decision = DataInstallerObjectOutcome.UPDATED;
		if (dataVersion != null) {
			// An existing object without a version predates versioning: it is updated.
			final Object existingVersionValue = existingObject.get(versionProperty);
			if (existingVersionValue != null) {
				final int comparison = dataVersion.compareTo(DataInstaller.readVersion(existingVersionValue, "Existing version '" + versionProperty + "'"));
				decision = (comparison > 0 ? DataInstallerObjectOutcome.UPDATED
						: (comparison == 0 ? DataInstallerObjectOutcome.UNCHANGED : DataInstallerObjectOutcome.OUTDATED));
			}
		}
		return decision;
	}

	/**
	 * Logs that a data object is not installed and builds its failed result.
	 *
	 * @param  dataObject The data object.
	 * @param  reason     Why it is not installed.
	 * @return            The failed result.
	 */
	private DataInstallerObjectResult buildNotInstalledResult(
			final Map<String, Object> dataObject,
			final String reason) {
		DataInstaller.LOGGER.error("Object '" + this.serializeForLog(dataObject) + "' not installed: " + reason);
		return new DataInstallerObjectResult(DataInstallerObjectOutcome.FAILED, DataInstaller.maskForEvent(dataObject), null, reason);
	}

	/**
	 * Installs a data object whose version (if any) is valid.
	 *
	 * @param  serviceClient      Service client.
	 * @param  dataSetMetadata    Data set metadata.
	 * @param  dataVersion        The data object's version (<code>null</code> when the data set has no versions).
	 * @param  dataObject         The data object.
	 * @param  searchOperationUrl Its search operation URL.
	 * @return                    What was done with it.
	 */
	private DataInstallerObjectResult installValidObject(
			final GenericRestServiceClient serviceClient,
			final DataInstallationMetadata dataSetMetadata,
			final BigDecimal dataVersion,
			final Map<String, Object> dataObject,
			final String searchOperationUrl) {
		// Retrieved object.
		Map<String, Object> existentDataObject = null;
		// Tries to get existent data.
		try {
			existentDataObject = (serviceClient
					.executeOperation(searchOperationUrl, HttpMethod.GET, null, null, null, new ParameterizedTypeReference<Map<String, Object>>() {})
					.getBody());
		}
		// If the object does not exist.
		catch (final Exception exception) {
			// Logs it.
			DataInstaller.LOGGER.debug("Object '" + this.serializeForLog(dataObject) + "' does not exist.", exception);
		}
		DataInstallerObjectOutcome outcome;
		String message = null;
		// If the object does not exist.
		if (existentDataObject == null) {
			// Tries to create the object.
			try {
				serviceClient.executeOperation(this.getActualServiceOperationUrl(dataSetMetadata.getServiceOperationUrl()), HttpMethod.POST, null, dataObject, null,
						new ParameterizedTypeReference<Void>() {});
				DataInstaller.LOGGER.debug("Object '" + this.serializeForLog(dataObject) + "' created.");
				outcome = DataInstallerObjectOutcome.CREATED;
			}
			// If the object cannot be created.
			catch (final Exception exception) {
				// Logs it.
				DataInstaller.LOGGER.error("Object '" + this.serializeForLog(dataObject) + "' could not be created.", exception);
				outcome = DataInstallerObjectOutcome.FAILED;
				message = exception.getLocalizedMessage();
			}
		}
		// If the data set is create-only, the existing object is kept.
		else if (dataSetMetadata.getCreateOnly()) {
			outcome = DataInstallerObjectOutcome.UNCHANGED;
			message = "The data set is create-only.";
		}
		// Otherwise, the object is updated, unless its version says otherwise.
		else {
			try {
				outcome = this.decideUpdateByVersion(dataSetMetadata.getVersionProperty(), dataVersion, existentDataObject);
				if (DataInstallerObjectOutcome.UPDATED.equals(outcome)) {
					serviceClient.executeOperation(
							this.getSearchOperationUrl(dataSetMetadata.getServiceOperationUrl(), "", dataSetMetadata.getIdPropertiesStrategy(),
									dataSetMetadata.getIdProperties(), existentDataObject),
							HttpMethod.PUT, null, dataObject, null, new ParameterizedTypeReference<Void>() {});
					DataInstaller.LOGGER.debug("Object '" + this.serializeForLog(dataObject) + "' updated.");
				}
				else {
					message = (DataInstallerObjectOutcome.UNCHANGED.equals(outcome) ? "The existing object already has this version."
							: "The existing object has a newer version.");
					DataInstaller.LOGGER.debug("Object '" + this.serializeForLog(dataObject) + "' kept: " + message);
				}
			}
			// If the object cannot be updated.
			catch (final Exception exception) {
				// Logs it.
				DataInstaller.LOGGER.error("Object '" + this.serializeForLog(dataObject) + "' could not be updated.", exception);
				outcome = DataInstallerObjectOutcome.FAILED;
				message = exception.getLocalizedMessage();
			}
		}
		return new DataInstallerObjectResult(outcome, DataInstaller.maskForEvent(dataObject), DataInstaller.maskForEvent(existentDataObject), message);
	}

	/**
	 * Installs a data object: creates it if it does not exist, or updates it (unless the data set is create-only
	 * or its version is not newer).
	 *
	 * @param  serviceClient      Service client.
	 * @param  dataSetMetadata    Data set metadata.
	 * @param  dataObject         The data object.
	 * @param  searchOperationUrl Its search operation URL.
	 * @return                    What was done with it.
	 */
	private DataInstallerObjectResult installObject(
			final GenericRestServiceClient serviceClient,
			final DataInstallationMetadata dataSetMetadata,
			final Map<String, Object> dataObject,
			final String searchOperationUrl) {
		// With versions, an object of the data set without a valid version fails before anything is done with it.
		BigDecimal dataVersion = null;
		String invalidVersion = null;
		if (StringUtils.isNotBlank(dataSetMetadata.getVersionProperty())) {
			try {
				dataVersion = DataInstaller.readVersion(dataObject.get(dataSetMetadata.getVersionProperty()),
						"Version property '" + dataSetMetadata.getVersionProperty() + "'");
			}
			catch (final IllegalArgumentException exception) {
				invalidVersion = exception.getLocalizedMessage();
			}
		}
		return (invalidVersion == null ? this.installValidObject(serviceClient, dataSetMetadata, dataVersion, dataObject, searchOperationUrl)
				: this.buildNotInstalledResult(dataObject, invalidVersion));
	}

	/**
	 * Install data set.
	 *
	 * @param  dataSetName     Data set name.
	 * @param  contentHash     Hash of the data set's resolved content.
	 * @param  dataSetMetadata Data set metadata.
	 * @return                 The installation event.
	 */
	private DataSetInstallationEvent installDataSet(
			final String dataSetName,
			final String contentHash,
			final DataInstallationMetadata dataSetMetadata) {
		DataSetInstallationEvent installationEvent;
		try {
			DataInstaller.LOGGER.info("Installing data for data set '" + dataSetName + "'.");
			// Gets the service client bean to be used.
			final GenericRestServiceClient serviceClient = this.getGenericRestServiceClient(dataSetMetadata.getServiceClientBean());
			// Search URLs, built for every object before any is installed: a bad search path template fails the
			// data set, and nothing is installed from it.
			final List<Map<String, Object>> dataObjects = dataSetMetadata.getData();
			final List<String> searchOperationUrls = dataObjects.stream()
					.map(dataObject -> this.getSearchOperationUrl(dataSetMetadata.getServiceOperationUrl(), dataSetMetadata.getSearchOperationPath(),
							dataSetMetadata.getSearchPropertiesStrategy(), dataSetMetadata.getSearchProperties(), dataObject))
					.toList();
			// Installs each data object.
			final List<DataInstallerObjectResult> objectResults = new ArrayList<>();
			for (int objectIndex = 0; objectIndex < dataObjects.size(); objectIndex++) {
				objectResults.add(this.installObject(serviceClient, dataSetMetadata, dataObjects.get(objectIndex), searchOperationUrls.get(objectIndex)));
			}
			installationEvent = new DataSetInstallationEvent(dataSetName, contentHash, DataSetInstallationStatus.INSTALLED, objectResults, null);
			// Logs the model data installation.
			DataInstaller.LOGGER.info("Data installer finished for '" + dataSetName + "' (URL: '" + dataSetMetadata.getServiceOperationUrl() + "') with '"
					+ installationEvent.count(DataInstallerObjectOutcome.CREATED) + "' created, '" + installationEvent.count(DataInstallerObjectOutcome.UPDATED)
					+ "' updated, '" + installationEvent.count(DataInstallerObjectOutcome.UNCHANGED) + "' unchanged, '"
					+ installationEvent.count(DataInstallerObjectOutcome.OUTDATED) + "' outdated and '" + installationEvent.count(DataInstallerObjectOutcome.FAILED)
					+ "' objects with errors.");
		}
		// If the data sets installation fails.
		catch (final Exception exception) {
			DataInstaller.LOGGER.error("Data installer finished for '" + dataSetName + "'.", exception);
			installationEvent = new DataSetInstallationEvent(dataSetName, contentHash, DataSetInstallationStatus.FAILED, List.of(), exception.getLocalizedMessage());
		}
		return installationEvent;
	}

	/**
	 * Publishes a data set installation event. A listener failure is logged and does not affect the
	 * installation.
	 *
	 * @param installationEvent The event.
	 */
	private void publishInstallationEvent(
			final DataSetInstallationEvent installationEvent) {
		try {
			this.eventPublisher.publishEvent(installationEvent);
		}
		catch (final RuntimeException exception) {
			DataInstaller.LOGGER.error("A listener of the installation of data set '" + installationEvent.dataSetName() + "' failed.", exception);
		}
	}

	/**
	 * Installs a data set, holding its locks unless the lock behavior is {@link DataInstallerLockBehavior#NONE} or
	 * there is no lock service, and publishes the installation event. A caller that must not block (startup, a
	 * request) does not wait for another instance: when the data set is busy with other content, the installation
	 * is handed to the installer's pool, which waits for it and publishes the event later.
	 *
	 * @param dataSetName     Data set name.
	 * @param contentHash     Hash of the data set's resolved content.
	 * @param dataSetMetadata Data set metadata.
	 * @param waitIfBusy      Whether this thread may wait for another instance.
	 */
	private void installDataSetAndPublishEvent(
			final String dataSetName,
			final String contentHash,
			final DataInstallationMetadata dataSetMetadata,
			final boolean waitIfBusy) {
		final DataInstallerLockBehavior lockBehavior = (dataSetMetadata.getLockBehavior() == null ? this.defaultLockBehavior
				: dataSetMetadata.getLockBehavior());
		final DataInstallerLock lock = this.dataInstallerLock.getIfAvailable();
		DataSetInstallationEvent installationEvent;
		// Without a lock (no lock transaction is opened).
		if ((lock == null) || DataInstallerLockBehavior.NONE.equals(lockBehavior)) {
			installationEvent = this.installDataSet(dataSetName, contentHash, dataSetMetadata);
		}
		// With the locks.
		else {
			final AtomicReference<DataSetInstallationEvent> lockedInstallationEvent = new AtomicReference<>();
			try {
				final DataInstallerLockResult<DataSetInstallationEvent> lockResult = lock.runLocked(dataSetName, contentHash, lockBehavior, waitIfBusy, () -> {
					lockedInstallationEvent.set(this.installDataSet(dataSetName, contentHash, dataSetMetadata));
					return lockedInstallationEvent.get();
				});
				installationEvent = switch (lockResult.outcome()) {
					case RAN -> lockResult.value();
					case SKIPPED -> {
						DataInstaller.LOGGER.info("Data set '" + dataSetName + "' skipped: another instance is installing it.");
						yield new DataSetInstallationEvent(dataSetName, contentHash, DataSetInstallationStatus.SKIPPED_LOCKED, List.of(),
								"Another instance is installing this data set.");
					}
					case BUSY -> this.deferInstallation(dataSetName, contentHash, dataSetMetadata);
				};
			}
			// The lock failed: before the installation (nothing installed), or after it (when committing the lock
			// transaction: the objects were installed, and their outcomes are kept).
			catch (final RuntimeException exception) {
				if (lockedInstallationEvent.get() == null) {
					DataInstaller.LOGGER.error("Data set '" + dataSetName + "' not installed: its lock could not be taken.", exception);
					installationEvent = new DataSetInstallationEvent(dataSetName, contentHash, DataSetInstallationStatus.FAILED, List.of(),
							exception.getLocalizedMessage());
				}
				else {
					DataInstaller.LOGGER.error("Data set '" + dataSetName + "' installed, but its lock could not be released.", exception);
					installationEvent = new DataSetInstallationEvent(dataSetName, contentHash, lockedInstallationEvent.get().status(), lockedInstallationEvent.get().objectResults(),
							"Installed, but the lock could not be released: " + exception.getLocalizedMessage());
				}
			}
		}
		// A deferred installation publishes its event when it ends.
		if (installationEvent != null) {
			this.publishInstallationEvent(installationEvent);
		}
	}

	/**
	 * Hands a data set busy with another instance's content to the installer's pool, which waits for it.
	 *
	 * @param  dataSetName     Data set name.
	 * @param  contentHash     Hash of the data set's resolved content.
	 * @param  dataSetMetadata Data set metadata.
	 * @return                 <code>null</code> (the event comes when the deferred installation ends), or a failed
	 *                         event when the pool rejects it.
	 */
	private DataSetInstallationEvent deferInstallation(
			final String dataSetName,
			final String contentHash,
			final DataInstallationMetadata dataSetMetadata) {
		DataSetInstallationEvent installationEvent = null;
		try {
			CompletableFuture.runAsync(() -> this.installDataSetAndPublishEvent(dataSetName, contentHash, dataSetMetadata, true), DataInstaller.THREAD_POOL);
			DataInstaller.LOGGER.info("Data set '" + dataSetName + "' is being installed by another instance with other content: waiting for it in the background.");
		}
		catch (final RejectedExecutionException exception) {
			DataInstaller.LOGGER.error("Data set '" + dataSetName + "' not installed: it could not wait for another instance in the background.", exception);
			installationEvent = new DataSetInstallationEvent(dataSetName, contentHash, DataSetInstallationStatus.FAILED, List.of(),
					exception.getLocalizedMessage());
		}
		return installationEvent;
	}

	/**
	 * Resolves the text placeholders of a data set or included resource: <code>${resource:...}</code>
	 * (the resource content as a JSON string) and <code>${property:...}</code>.
	 *
	 * @param  content The content.
	 * @return         The content with the text placeholders resolved.
	 */
	private String resolveTextPlaceholders(
			final String content) {
		String resolvedContent = Pattern.compile(DataInstaller.RESOURCE_PATTERN).matcher(content)
				.replaceAll(result -> this.getResourceContent(result.group(1)));
		resolvedContent = Pattern.compile(DataInstaller.PROPERTY_PATTERN).matcher(resolvedContent)
				.replaceAll(result -> this.valueResolver.resolveStringValue("${" + result.group(1) + "}"));
		return resolvedContent;
	}

	/**
	 * Gets a resource included by a data set.
	 *
	 * @param  location The resource location.
	 * @return          The resource.
	 */
	private Resource getIncludedResource(
			final String location) {
		final Resource resource = this.resourcePatternResolver.getResource(location);
		if (!resource.exists()) {
			throw new IllegalArgumentException("Included resource '" + location + "' does not exist.");
		}
		return resource;
	}

	/**
	 * Identifies a resource included by a data set, to detect include cycles: its URI as the resource
	 * loader resolves it (which cleans the path, so <code>classpath:a.json</code> and
	 * <code>classpath:/a.json</code> are the same resource), normalized. Spellings with different
	 * prefixes (<code>file:</code> and <code>classpath:</code> for one file) are not matched; a cycle
	 * through them still fails, at the include depth limit.
	 *
	 * @param  location The resource location.
	 * @return          The resource identifier (its normalized URI).
	 */
	private String identifyIncludedResource(
			final String location) {
		try {
			return this.getIncludedResource(location).getURI().normalize().toString();
		}
		catch (final IOException exception) {
			throw new UncheckedIOException("Included resource '" + location + "' could not be identified.", exception);
		}
	}

	/**
	 * Reads a resource included by a data set, with its text placeholders resolved.
	 *
	 * @param  location The resource location.
	 * @return          The resource content.
	 */
	private String readIncludedResource(
			final String location) {
		try {
			return this.resolveTextPlaceholders(StreamUtils.copyToString(this.getIncludedResource(location).getInputStream(), StandardCharsets.UTF_8));
		}
		catch (final IOException exception) {
			throw new UncheckedIOException("Included resource '" + location + "' could not be read.", exception);
		}
	}

	/**
	 * Resolves the JSON includes of a data set (see {@link DataSetIncludeResolver}).
	 *
	 * @param  dataSetContent The data set content, text placeholders resolved.
	 * @return                The data set content with its includes resolved.
	 */
	private String resolveIncludes(
			final String dataSetContent) {
		return new DataSetIncludeResolver(this.objectMapper, this::identifyIncludedResource, this::readIncludedResource).resolve(dataSetContent);
	}

	/**
	 * Hashes a data set's resolved content.
	 *
	 * @param  dataSetContent The content.
	 * @return                Its SHA-256 hash, in hexadecimal.
	 */
	private static String hashContent(
			final String dataSetContent) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(dataSetContent.getBytes(StandardCharsets.UTF_8)));
		}
		catch (final NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available.", exception);
		}
	}

	/**
	 * A data set read: its resolved content and metadata.
	 *
	 * @param resolvedContent The content, placeholders and includes resolved.
	 * @param metadata        The metadata parsed from it.
	 */
	private record ResolvedDataSet(
			String resolvedContent,
			DataInstallationMetadata metadata) {}

	/**
	 * Reads a data set: resolves its placeholders and includes, and parses its metadata.
	 *
	 * @param  originalContent The data set's own text.
	 * @return                 The resolved data set.
	 * @throws Exception       If the data set cannot be read.
	 */
	private ResolvedDataSet readDataSet(
			final String originalContent) throws Exception {
		final String dataSetContent = this.resolveTextPlaceholders(originalContent);
		// Only a data set whose own text may have includes is resolved (text inserted by the other
		// placeholders does not turn includes on), and then installed from the resolved text.
		final String resolvedContent = (DataSetIncludeResolver.mayHaveIncludes(originalContent) ? this.resolveIncludes(dataSetContent) : dataSetContent);
		return new ResolvedDataSet(resolvedContent, ObjectMapperHelper.deserialize(this.objectMapper, resolvedContent, DataInstallationMetadata.class, false));
	}

	/**
	 * Installs a data set (synchronously or not, as its metadata says).
	 *
	 * @param dataSetName     The data set name.
	 * @param contentHash     Hash of the data set's resolved content.
	 * @param dataSetMetadata The data set metadata.
	 */
	private void installDataSetContent(
			final String dataSetName,
			final String contentHash,
			final DataInstallationMetadata dataSetMetadata) {
		if (dataSetMetadata.getAsynchronously()) {
			CompletableFuture.runAsync(new Runnable() {

				@Override
				public void run() {
					DataInstaller.this.installDataSetAndPublishEvent(dataSetName, contentHash, dataSetMetadata, true);
				}
			}, DataInstaller.THREAD_POOL);
		}
		else {
			// Installs the data set (without waiting for another instance on this thread).
			this.installDataSetAndPublishEvent(dataSetName, contentHash, dataSetMetadata, false);
		}
	}

	/**
	 * Processes and installs a single data set resource. A data set that cannot be read (its text, placeholders,
	 * includes or metadata) is not installed and is reported as failed; the other data sets are still installed.
	 *
	 * @param dataSet The resource to install.
	 */
	private void installResource(
			final Resource dataSet) {
		final String dataSetName = dataSet.getFilename();
		// If the data should be ignored.
		if (CollectionUtils.isNotEmpty(this.ignoreData)
				&& this.ignoreData.stream().anyMatch(currentIgnoredData -> dataSetName.matches(currentIgnoredData))) {
			// Logs it.
			DataInstaller.LOGGER.info("Ignoring data installation for data set '" + dataSetName + "'.");
		}
		// Otherwise, installs it, unless it cannot be read.
		else {
			ResolvedDataSet resolvedDataSet = null;
			try {
				resolvedDataSet = this.readDataSet(StreamUtils.copyToString(dataSet.getInputStream(), Charset.forName("UTF-8")));
			}
			// If the data set cannot be read, none of it is installed (installing part of an object would be worse
			// than installing none of it).
			catch (final Exception exception) {
				DataInstaller.LOGGER.error("Data set '" + dataSetName + "' not installed: its content could not be parsed or its includes resolved.", exception);
				this.publishInstallationEvent(
						new DataSetInstallationEvent(dataSetName, null, DataSetInstallationStatus.FAILED, List.of(), exception.getLocalizedMessage()));
			}
			if (resolvedDataSet != null) {
				this.installDataSetContent(dataSetName, DataInstaller.hashContent(resolvedDataSet.resolvedContent()), resolvedDataSet.metadata());
			}
		}
	}

	/**
	 * Installs data.
	 */
	@ResponseStatus(HttpStatus.OK)
	@RequestMapping(method = { RequestMethod.POST, RequestMethod.GET })
	public void install() {
		// Tries to install data.
		try {
			DataInstaller.LOGGER.info("Starting data installer.");
			// Gets the data sets to be installed.
			final Resource[] dataSets = this.resourcePatternResolver.getResources(this.data);
			// Sorts the data sets by name.
			Arrays.sort(dataSets, new Comparator<Resource>() {
				/**
				 * @see java.util.Comparator#compare(java.lang.Object, java.lang.Object)
				 */
				@Override
				public final int compare(
						final Resource resource1,
						final Resource resource2) {
					return resource1.getFilename().compareTo(resource2.getFilename());
				}
			});
			// Installs each data set.
			for (final Resource dataSet : dataSets) {
				this.installResource(dataSet);
			}
			DataInstaller.LOGGER.info("Finishing data installer");
		}
		// If the data cannot be installed.
		catch (final Exception exception) {
			// Logs it.
			DataInstaller.LOGGER.error("Data could not be installed.", exception);
		}
	}

	/**
	 * Installs a specific data file by name.
	 *
	 * @param fileName The file name to install.
	 */
	@ResponseStatus(HttpStatus.OK)
	@RequestMapping(
			path = "/{fileName}",
			method = { RequestMethod.POST, RequestMethod.GET }
	)
	public void install(
			@PathVariable
			final String fileName) {
		// Tries to install data.
		try {
			DataInstaller.LOGGER.info("Starting data installer for file '" + fileName + "'.");
			// Gets the data sets to be installed.
			final Resource[] dataSets = this.resourcePatternResolver.getResources(this.data);
			// Finds the matching data set.
			boolean found = false;
			for (final Resource dataSet : dataSets) {
				if (dataSet.getFilename().equals(fileName)) {
					this.installResource(dataSet);
					found = true;
					break;
				}
			}
			if (!found) {
				DataInstaller.LOGGER.warn("Data file '" + fileName + "' not found.");
			}
			DataInstaller.LOGGER.info("Finishing data installer for file '" + fileName + "'.");
		}
		// If the data cannot be installed.
		catch (final Exception exception) {
			// Logs it.
			DataInstaller.LOGGER.error("Data could not be installed for file '" + fileName + "'.", exception);
		}
	}

	/**
	 * @see org.springframework.context.ApplicationListener#onApplicationEvent(org.springframework.context.ApplicationEvent)
	 */
	@Override
	public void onApplicationEvent(
			final ApplicationReadyEvent event) {
		this.install();
	}

}
