package org.coldis.library.service.installer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Resolves the JSON includes of a data set, so a data set can reference JSON kept in other resources
 * instead of copying it:
 * <ul>
 * <li>A string value that is exactly <code>"${json:location}"</code> is replaced by the JSON in that
 * resource (an object, an array or a scalar).</li>
 * <li>An object's <code>"$include"</code> (one location or a list of them) merges the JSON objects in
 * those resources into it, in order. Two includes defining the same property is an error; a property
 * written in the object itself replaces an included one.</li>
 * </ul>
 * Included resources may include others. A cycle, a missing resource, a resource that is not JSON, an
 * <code>"$include"</code> of something that is not an object, or a <code>${json:}</code> placeholder
 * that is only part of a string fails the resolution. A data set with no include is returned unchanged.
 */
public class DataSetIncludeResolver {

	/**
	 * Key of the property that merges JSON objects into the object holding it.
	 */
	public static final String INCLUDE_KEY = "$include";

	/**
	 * Start of a JSON placeholder.
	 */
	private static final String JSON_PLACEHOLDER_START = "${json:";

	/**
	 * A string value that is exactly a JSON placeholder.
	 */
	private static final Pattern JSON_PLACEHOLDER = Pattern.compile("^\\$\\{json:([^\\}]+)\\}$");

	/**
	 * Object mapper.
	 */
	private final ObjectMapper objectMapper;

	/**
	 * Reads the text of a resource, given its location (failing if it does not exist).
	 */
	private final Function<String, String> resourceReader;

	/**
	 * Constructor.
	 *
	 * @param objectMapper   Object mapper.
	 * @param resourceReader Reads the text of a resource, given its location (failing if it does not
	 *                           exist).
	 */
	public DataSetIncludeResolver(final ObjectMapper objectMapper, final Function<String, String> resourceReader) {
		super();
		this.objectMapper = objectMapper;
		this.resourceReader = resourceReader;
	}

	/**
	 * Parses JSON text.
	 *
	 * @param  content     JSON text.
	 * @param  description What the text is, for the error message.
	 * @return             The parsed JSON.
	 */
	private JsonNode parse(
			final String content,
			final String description) {
		try {
			return this.objectMapper.readTree(content);
		}
		catch (final JsonProcessingException exception) {
			throw new IllegalArgumentException(description + " is not valid JSON.", exception);
		}
	}

	/**
	 * Gets the locations an <code>"$include"</code> names.
	 *
	 * @param  includeNode The <code>"$include"</code> value.
	 * @return             The locations, in order.
	 */
	private List<String> getIncludeLocations(
			final JsonNode includeNode) {
		final List<String> locations = new ArrayList<>();
		// One location.
		if (includeNode.isTextual()) {
			locations.add(includeNode.asText());
		}
		// A list of locations.
		else if (includeNode.isArray() && includeNode.valueStream().allMatch(JsonNode::isTextual)) {
			includeNode.valueStream().forEach(location -> locations.add(location.asText()));
		}
		// Anything else.
		else {
			throw new IllegalArgumentException("'" + DataSetIncludeResolver.INCLUDE_KEY + "' must be a resource location or a list of them.");
		}
		return locations;
	}

	/**
	 * Reads an included resource and resolves its own includes.
	 *
	 * @param  location     The resource location.
	 * @param  includeChain The locations being included, outermost first (to detect cycles).
	 * @return              The resolved JSON.
	 */
	private JsonNode readIncluded(
			final String location,
			final List<String> includeChain) {
		if (includeChain.contains(location)) {
			throw new IllegalArgumentException("Include cycle: " + String.join(" -> ", includeChain) + " -> " + location + ".");
		}
		includeChain.add(location);
		try {
			return this.resolve(this.parse(this.resourceReader.apply(location), "Included resource '" + location + "'"), includeChain);
		}
		finally {
			includeChain.remove(includeChain.size() - 1);
		}
	}

	/**
	 * Resolves the includes of an object: merges its <code>"$include"</code> objects, then its own
	 * properties.
	 *
	 * @param  object       The object.
	 * @param  includeChain The locations being included, outermost first.
	 * @return              The resolved object.
	 */
	private ObjectNode resolveObject(
			final ObjectNode object,
			final List<String> includeChain) {
		final ObjectNode resolvedObject = this.objectMapper.createObjectNode();
		// Merges the included objects, in order.
		final JsonNode includeNode = object.get(DataSetIncludeResolver.INCLUDE_KEY);
		if (includeNode != null) {
			for (final String location : this.getIncludeLocations(includeNode)) {
				final JsonNode includedObject = this.readIncluded(location, includeChain);
				if (!includedObject.isObject()) {
					throw new IllegalArgumentException("Included resource '" + location + "' must hold a JSON object to be merged by '"
							+ DataSetIncludeResolver.INCLUDE_KEY + "'.");
				}
				for (final Map.Entry<String, JsonNode> includedProperty : includedObject.properties()) {
					if (resolvedObject.has(includedProperty.getKey())) {
						throw new IllegalArgumentException(
								"Property '" + includedProperty.getKey() + "' is included twice (again by '" + location + "').");
					}
					resolvedObject.set(includedProperty.getKey(), includedProperty.getValue());
				}
			}
		}
		// Then the object's own properties, which replace included ones.
		for (final Map.Entry<String, JsonNode> property : object.properties()) {
			if (!DataSetIncludeResolver.INCLUDE_KEY.equals(property.getKey())) {
				resolvedObject.set(property.getKey(), this.resolve(property.getValue(), includeChain));
			}
		}
		return resolvedObject;
	}

	/**
	 * Resolves the includes of a JSON node.
	 *
	 * @param  node         The node.
	 * @param  includeChain The locations being included, outermost first.
	 * @return              The resolved node.
	 */
	private JsonNode resolve(
			final JsonNode node,
			final List<String> includeChain) {
		JsonNode resolvedNode = node;
		// An object.
		if (node.isObject()) {
			resolvedNode = this.resolveObject((ObjectNode) node, includeChain);
		}
		// An array.
		else if (node.isArray()) {
			final ArrayNode resolvedArray = this.objectMapper.createArrayNode();
			node.valueStream().forEach(item -> resolvedArray.add(this.resolve(item, includeChain)));
			resolvedNode = resolvedArray;
		}
		// A string with a JSON placeholder.
		else if (node.isTextual() && node.asText().contains(DataSetIncludeResolver.JSON_PLACEHOLDER_START)) {
			final Matcher placeholder = DataSetIncludeResolver.JSON_PLACEHOLDER.matcher(node.asText());
			if (!placeholder.matches()) {
				throw new IllegalArgumentException("A '" + DataSetIncludeResolver.JSON_PLACEHOLDER_START
						+ "...}' placeholder must be the whole string value, but found it in: '" + node.asText() + "'.");
			}
			resolvedNode = this.readIncluded(placeholder.group(1), includeChain);
		}
		return resolvedNode;
	}

	/**
	 * Resolves the includes of a data set.
	 *
	 * @param  dataSetContent The data set JSON (placeholders other than includes already resolved).
	 * @return                The data set JSON with every include resolved, or the same text when it
	 *                        has none.
	 */
	public String resolve(
			final String dataSetContent) {
		String resolvedContent = dataSetContent;
		// Only data sets that may have includes are parsed and written again, so the others keep their
		// exact text (and its leniencies).
		if (dataSetContent.contains(DataSetIncludeResolver.INCLUDE_KEY) || dataSetContent.contains(DataSetIncludeResolver.JSON_PLACEHOLDER_START)) {
			final JsonNode resolvedDataSet = this.resolve(this.parse(dataSetContent, "The data set"), new ArrayList<>());
			try {
				resolvedContent = this.objectMapper.writeValueAsString(resolvedDataSet);
			}
			catch (final JsonProcessingException exception) {
				throw new IllegalStateException("The resolved data set could not be written.", exception);
			}
		}
		return resolvedContent;
	}

}
