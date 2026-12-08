package org.coldis.library.test.service.exception;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.reflect.MethodUtils;
import org.coldis.library.exception.BusinessException;
import org.coldis.library.exception.IntegrationException;
import org.coldis.library.helper.ObjectHelper;
import org.coldis.library.helper.ReflectionHelper;
import org.coldis.library.model.SimpleMessage;
import org.coldis.library.service.client.GenericRestServiceClient;
import org.coldis.library.service.client.generator.ServiceClientOperation;
import org.coldis.library.service.jms.JmsTemplateHelper;
import org.coldis.library.service.jms.JmsMessage;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.EmbeddedValueResolverAware;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringValueResolver;

/**
 * Exception handler service.
  */
@Service
@SuppressWarnings({ "rawtypes", "unchecked" })
public class ExceptionHandlerServiceClient implements ApplicationContextAware, EmbeddedValueResolverAware {

	/** Application context. */
	private ApplicationContext applicationContext;

	/** Value resolver. */
	private StringValueResolver valueResolver;

	/**
	 * Fixed endpoint.
	 */
	private String fixedEndpoint;

	/**
	 * Endpoint bean.
	 */
	private Object endpointBean;

	/**
	 * Endpoint bean property.
	 */
	private String endpointBeanProperty = "endpoint";
	
	/** 
	 * Service path.
	 */
	@Value("")
	private String servicePath;

	/**
	 * Always-sync.
	 */
	@Value("${org.coldis.library.service-client.always-sync:false}")
	private Boolean alwaysSync;

	/**
	 * Read timeout of this client's calls, in seconds:
	 * org.coldis.library.service-client.timeout.ExceptionHandlerServiceClient (none, zero or negative: the template's).
	 * Applies only to templates whose request factory is the library's (ServiceClientRequestFactory).
	 * The key sits under the global timeout's, so in YAML it is written flat (quoted), not nested.
	 */
	@Value("${org.coldis.library.service-client.timeout.ExceptionHandlerServiceClient:#{null}}")
	private Long readTimeoutSeconds;

	/**
	 * JMS template.
	 */
	@Autowired(required = false)
	private JmsTemplate jmsTemplate;

	/**
	 * JMS template helper.
	 */
	@Autowired(required = false)
	private JmsTemplateHelper jmsTemplateHelper;

	/**
	 * Service client.
	 */
	@Autowired
	@Qualifier(value = "restServiceClient")
	private GenericRestServiceClient serviceClient;
	
	/**
	 * Sets the service client.
	 * @param serviceClient Service client.
	 */
	public void setServiceClient(final GenericRestServiceClient serviceClient) {
		this.serviceClient = serviceClient;
	}

	/**
	 * No arguments constructor.
	 */
	public ExceptionHandlerServiceClient() {
		super();
	}

	/**
	 * @see ApplicationContextAware#
	 *     setApplicationContext(org.springframework.context.ApplicationContext)
	 */
	@Override
	public void setApplicationContext(final ApplicationContext applicationContext) {
		this.applicationContext = applicationContext;
	}


	/**
	 * @see org.springframework.context.EmbeddedValueResolverAware#
	 *      setEmbeddedValueResolver(org.springframework.util.StringValueResolver)
	 */
	@Override
	public void setEmbeddedValueResolver(final StringValueResolver resolver) {
		valueResolver = resolver;
	}

	/**
	 * Gets the fixed endpoint.
	 * @return The fixed endpoint.
	 */
	private String getFixedEndpoint() {
		this.fixedEndpoint = (this.fixedEndpoint == null ? this.valueResolver.resolveStringValue("http://localhost:${local.server.port}/exception") : this.fixedEndpoint);
		this.fixedEndpoint = (this.fixedEndpoint == null ? "" : this.fixedEndpoint);
		return this.fixedEndpoint;
	}

	/**
	 * Gets the endpoint bean.
	 * @return The endpoint bean.
	 */
	private Object getEndpointBean() {
		this.endpointBean = (this.endpointBean == null && StringUtils.isEmpty(this.getFixedEndpoint()) ? this.applicationContext.getBean("") : this.endpointBean);
		return this.endpointBean;
	}

	/**
	 * Gets the dynamic endpoint.
	 * @return The dynamic endpoint.
	 */
	private String getActualEndpoint() {
		String endpoint = this.getFixedEndpoint();
		final Object endpointBean = this.getEndpointBean();
		if (endpointBean != null && StringUtils.isNotBlank(this.endpointBeanProperty)) {
			endpoint = (String) ReflectionHelper.getAttribute(endpointBean, this.endpointBeanProperty);
			endpoint = (endpoint != null && endpoint.contains("${") ? valueResolver.resolveStringValue(endpoint) : endpoint);
		}
		return endpoint;
	}

	/**
	 * Gets all available endpoints (the operation fails over them).
	 * @return All available endpoints.
	 */
	private List<String> getEndpoints() {
		String endpoints = this.getActualEndpoint();
		return (endpoints == null ? null : List.of(endpoints.split(",")));
	}

	/**
	 * Gets the service path.
	 * @return The service path.
	 */
	private String getPath() {
		String actualPath = (this.servicePath == null ? "" : this.servicePath);
		actualPath = (StringUtils.isBlank(actualPath) || actualPath.startsWith("/") ? actualPath : "/" + actualPath);
		return actualPath;
	}
	

	/**
	 * Endpoint for the operation.
	 */
	@Value("business")
	private String endpointPath1;

	/**
	 * Test service.

 @param  code              Message code.
 @param  parameters        Parameters.
 @throws BusinessException Exception.

	 * @throws BusinessException Any expected errors.
	 */
	
	public void businessExceptionService(
java.lang.String code,
java.lang.Object[] parameters
			) throws BusinessException {
		// Operation parameters.
		String endpointPath = endpointPath1;
		endpointPath = (StringUtils.isBlank(endpointPath) || endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath);
		StringBuilder pathAndQuery = new StringBuilder(this.getPath() + endpointPath + "?");
		final HttpMethod method = HttpMethod.POST;
		final MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
		Object body = null;
		final Map<String, Object> uriParameters = new HashMap<>();
		final MultiValueMap<String, Object> partParameters = new LinkedMultiValueMap<>();
		final ParameterizedTypeReference<?> returnType =
				new ParameterizedTypeReference<Void>() {};
		// Adds the content type headers.
		GenericRestServiceClient.addContentTypeHeaders(headers,
MediaType.APPLICATION_JSON_VALUE);
		// If the parameter is an array.
		if (code != null && code.getClass().isArray()) {
			// For each item.
			java.util.List codes = java.util.Arrays.asList(code);
			for (Integer parameterItemIndex = 0; parameterItemIndex < codes.size(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("code" + parameterItemIndex, codes.get(parameterItemIndex));
				pathAndQuery.append("code={code" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is a collection.
		else if (code != null && java.lang.Iterable.class.isAssignableFrom(code.getClass())) {
			// For each item.
			java.util.Iterator codes = ((java.lang.Iterable)(java.lang.Object) code).iterator();
			for (Integer parameterItemIndex = 0; codes.hasNext(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("code" + parameterItemIndex, codes.next());
				pathAndQuery.append("code={code" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is not a collection nor an array.
		else if (code != null) {
			// Adds the URI parameter to the map.
			uriParameters.put("code", code);
			pathAndQuery.append("code={code}&");
		}
		// If the parameter is an array.
		if (parameters != null && parameters.getClass().isArray()) {
			// For each item.
			java.util.List parameterss = java.util.Arrays.asList(parameters);
			for (Integer parameterItemIndex = 0; parameterItemIndex < parameterss.size(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("parameters" + parameterItemIndex, parameterss.get(parameterItemIndex));
				pathAndQuery.append("parameters={parameters" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is a collection.
		else if (parameters != null && java.lang.Iterable.class.isAssignableFrom(parameters.getClass())) {
			// For each item.
			java.util.Iterator parameterss = ((java.lang.Iterable)(java.lang.Object) parameters).iterator();
			for (Integer parameterItemIndex = 0; parameterss.hasNext(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("parameters" + parameterItemIndex, parameterss.next());
				pathAndQuery.append("parameters={parameters" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is not a collection nor an array.
		else if (parameters != null) {
			// Adds the URI parameter to the map.
			uriParameters.put("parameters", parameters);
			pathAndQuery.append("parameters={parameters}&");
		}
		// Executes the operation (failing over the endpoints) and returns the response.
this.serviceClient.executeOperation(this.getEndpoints(), pathAndQuery.toString(), method, headers,
				partParameters.isEmpty() ? body : partParameters,
				uriParameters, returnType, null,
				(this.readTimeoutSeconds == null ? null : java.time.Duration.ofSeconds(this.readTimeoutSeconds)), "ExceptionHandlerServiceClient");
				
	}
	

	/**
	 * Endpoint for the operation.
	 */
	@Value("business-status")
	private String endpointPath2;

	/**
	 * Test service: a business exception with the given status and no explicit
 retry in.

 @param  status            Status code.
 @throws BusinessException Exception.

	 * @throws BusinessException Any expected errors.
	 */
	
	public void businessExceptionWithStatusService(
java.lang.Integer status
			) throws BusinessException {
		// Operation parameters.
		String endpointPath = endpointPath2;
		endpointPath = (StringUtils.isBlank(endpointPath) || endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath);
		StringBuilder pathAndQuery = new StringBuilder(this.getPath() + endpointPath + "?");
		final HttpMethod method = HttpMethod.POST;
		final MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
		Object body = null;
		final Map<String, Object> uriParameters = new HashMap<>();
		final MultiValueMap<String, Object> partParameters = new LinkedMultiValueMap<>();
		final ParameterizedTypeReference<?> returnType =
				new ParameterizedTypeReference<Void>() {};
		// Adds the content type headers.
		GenericRestServiceClient.addContentTypeHeaders(headers,
MediaType.APPLICATION_JSON_VALUE);
		// If the parameter is an array.
		if (status != null && status.getClass().isArray()) {
			// For each item.
			java.util.List statuss = java.util.Arrays.asList(status);
			for (Integer parameterItemIndex = 0; parameterItemIndex < statuss.size(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("status" + parameterItemIndex, statuss.get(parameterItemIndex));
				pathAndQuery.append("status={status" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is a collection.
		else if (status != null && java.lang.Iterable.class.isAssignableFrom(status.getClass())) {
			// For each item.
			java.util.Iterator statuss = ((java.lang.Iterable)(java.lang.Object) status).iterator();
			for (Integer parameterItemIndex = 0; statuss.hasNext(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("status" + parameterItemIndex, statuss.next());
				pathAndQuery.append("status={status" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is not a collection nor an array.
		else if (status != null) {
			// Adds the URI parameter to the map.
			uriParameters.put("status", status);
			pathAndQuery.append("status={status}&");
		}
		// Executes the operation (failing over the endpoints) and returns the response.
this.serviceClient.executeOperation(this.getEndpoints(), pathAndQuery.toString(), method, headers,
				partParameters.isEmpty() ? body : partParameters,
				uriParameters, returnType, null,
				(this.readTimeoutSeconds == null ? null : java.time.Duration.ofSeconds(this.readTimeoutSeconds)), "ExceptionHandlerServiceClient");
				
	}
	

	/**
	 * Endpoint for the operation.
	 */
	@Value("integration")
	private String endpointPath3;

	/**
	 * Test service.

 @param  code                 Message code.
 @param  parameters           Parameters.
 @throws IntegrationException Exception.

	 * @throws BusinessException Any expected errors.
	 */
	
	public void integrationExceptionService(
java.lang.String code,
java.lang.Object[] parameters
			) throws BusinessException {
		// Operation parameters.
		String endpointPath = endpointPath3;
		endpointPath = (StringUtils.isBlank(endpointPath) || endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath);
		StringBuilder pathAndQuery = new StringBuilder(this.getPath() + endpointPath + "?");
		final HttpMethod method = HttpMethod.POST;
		final MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
		Object body = null;
		final Map<String, Object> uriParameters = new HashMap<>();
		final MultiValueMap<String, Object> partParameters = new LinkedMultiValueMap<>();
		final ParameterizedTypeReference<?> returnType =
				new ParameterizedTypeReference<Void>() {};
		// Adds the content type headers.
		GenericRestServiceClient.addContentTypeHeaders(headers,
MediaType.APPLICATION_JSON_VALUE);
		// If the parameter is an array.
		if (code != null && code.getClass().isArray()) {
			// For each item.
			java.util.List codes = java.util.Arrays.asList(code);
			for (Integer parameterItemIndex = 0; parameterItemIndex < codes.size(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("code" + parameterItemIndex, codes.get(parameterItemIndex));
				pathAndQuery.append("code={code" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is a collection.
		else if (code != null && java.lang.Iterable.class.isAssignableFrom(code.getClass())) {
			// For each item.
			java.util.Iterator codes = ((java.lang.Iterable)(java.lang.Object) code).iterator();
			for (Integer parameterItemIndex = 0; codes.hasNext(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("code" + parameterItemIndex, codes.next());
				pathAndQuery.append("code={code" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is not a collection nor an array.
		else if (code != null) {
			// Adds the URI parameter to the map.
			uriParameters.put("code", code);
			pathAndQuery.append("code={code}&");
		}
		// If the parameter is an array.
		if (parameters != null && parameters.getClass().isArray()) {
			// For each item.
			java.util.List parameterss = java.util.Arrays.asList(parameters);
			for (Integer parameterItemIndex = 0; parameterItemIndex < parameterss.size(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("parameters" + parameterItemIndex, parameterss.get(parameterItemIndex));
				pathAndQuery.append("parameters={parameters" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is a collection.
		else if (parameters != null && java.lang.Iterable.class.isAssignableFrom(parameters.getClass())) {
			// For each item.
			java.util.Iterator parameterss = ((java.lang.Iterable)(java.lang.Object) parameters).iterator();
			for (Integer parameterItemIndex = 0; parameterss.hasNext(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("parameters" + parameterItemIndex, parameterss.next());
				pathAndQuery.append("parameters={parameters" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is not a collection nor an array.
		else if (parameters != null) {
			// Adds the URI parameter to the map.
			uriParameters.put("parameters", parameters);
			pathAndQuery.append("parameters={parameters}&");
		}
		// Executes the operation (failing over the endpoints) and returns the response.
this.serviceClient.executeOperation(this.getEndpoints(), pathAndQuery.toString(), method, headers,
				partParameters.isEmpty() ? body : partParameters,
				uriParameters, returnType, null,
				(this.readTimeoutSeconds == null ? null : java.time.Duration.ofSeconds(this.readTimeoutSeconds)), "ExceptionHandlerServiceClient");
				
	}
	

	/**
	 * Endpoint for the operation.
	 */
	@Value("integration-content")
	private String endpointPath4;

	/**
	 * Test service.

 @param  code                 Message code.
 @param  content              Message content.
 @throws IntegrationException Exception.

	 * @throws BusinessException Any expected errors.
	 */
	
	public void integrationExceptionWithContentService(
java.lang.String code,
java.lang.String content
			) throws BusinessException {
		// Operation parameters.
		String endpointPath = endpointPath4;
		endpointPath = (StringUtils.isBlank(endpointPath) || endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath);
		StringBuilder pathAndQuery = new StringBuilder(this.getPath() + endpointPath + "?");
		final HttpMethod method = HttpMethod.POST;
		final MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
		Object body = null;
		final Map<String, Object> uriParameters = new HashMap<>();
		final MultiValueMap<String, Object> partParameters = new LinkedMultiValueMap<>();
		final ParameterizedTypeReference<?> returnType =
				new ParameterizedTypeReference<Void>() {};
		// Adds the content type headers.
		GenericRestServiceClient.addContentTypeHeaders(headers,
MediaType.APPLICATION_JSON_VALUE);
		// If the parameter is an array.
		if (code != null && code.getClass().isArray()) {
			// For each item.
			java.util.List codes = java.util.Arrays.asList(code);
			for (Integer parameterItemIndex = 0; parameterItemIndex < codes.size(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("code" + parameterItemIndex, codes.get(parameterItemIndex));
				pathAndQuery.append("code={code" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is a collection.
		else if (code != null && java.lang.Iterable.class.isAssignableFrom(code.getClass())) {
			// For each item.
			java.util.Iterator codes = ((java.lang.Iterable)(java.lang.Object) code).iterator();
			for (Integer parameterItemIndex = 0; codes.hasNext(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("code" + parameterItemIndex, codes.next());
				pathAndQuery.append("code={code" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is not a collection nor an array.
		else if (code != null) {
			// Adds the URI parameter to the map.
			uriParameters.put("code", code);
			pathAndQuery.append("code={code}&");
		}
		// If the parameter is an array.
		if (content != null && content.getClass().isArray()) {
			// For each item.
			java.util.List contents = java.util.Arrays.asList(content);
			for (Integer parameterItemIndex = 0; parameterItemIndex < contents.size(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("content" + parameterItemIndex, contents.get(parameterItemIndex));
				pathAndQuery.append("content={content" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is a collection.
		else if (content != null && java.lang.Iterable.class.isAssignableFrom(content.getClass())) {
			// For each item.
			java.util.Iterator contents = ((java.lang.Iterable)(java.lang.Object) content).iterator();
			for (Integer parameterItemIndex = 0; contents.hasNext(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("content" + parameterItemIndex, contents.next());
				pathAndQuery.append("content={content" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is not a collection nor an array.
		else if (content != null) {
			// Adds the URI parameter to the map.
			uriParameters.put("content", content);
			pathAndQuery.append("content={content}&");
		}
		// Executes the operation (failing over the endpoints) and returns the response.
this.serviceClient.executeOperation(this.getEndpoints(), pathAndQuery.toString(), method, headers,
				partParameters.isEmpty() ? body : partParameters,
				uriParameters, returnType, null,
				(this.readTimeoutSeconds == null ? null : java.time.Duration.ofSeconds(this.readTimeoutSeconds)), "ExceptionHandlerServiceClient");
				
	}
	

	/**
	 * Endpoint for the operation.
	 */
	@Value("class-cast")
	private String endpointPath5;

	/**
	 * Test service.

 @return Never returns.

	 * @throws BusinessException Any expected errors.
	 */
	
	public java.lang.String classCastExceptionService(

			) throws BusinessException {
		// Operation parameters.
		String endpointPath = endpointPath5;
		endpointPath = (StringUtils.isBlank(endpointPath) || endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath);
		StringBuilder pathAndQuery = new StringBuilder(this.getPath() + endpointPath + "?");
		final HttpMethod method = HttpMethod.POST;
		final MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
		Object body = null;
		final Map<String, Object> uriParameters = new HashMap<>();
		final MultiValueMap<String, Object> partParameters = new LinkedMultiValueMap<>();
		final ParameterizedTypeReference<java.lang.String> returnType =
				new ParameterizedTypeReference<java.lang.String>() {};
		// Adds the content type headers.
		GenericRestServiceClient.addContentTypeHeaders(headers,
MediaType.APPLICATION_JSON_VALUE);
		// Executes the operation (failing over the endpoints) and returns the response.
return this.serviceClient.executeOperation(this.getEndpoints(), pathAndQuery.toString(), method, headers,
				partParameters.isEmpty() ? body : partParameters,
				uriParameters, returnType, null,
				(this.readTimeoutSeconds == null ? null : java.time.Duration.ofSeconds(this.readTimeoutSeconds)), "ExceptionHandlerServiceClient").getBody();
				
	}
	

	/**
	 * Endpoint for the operation.
	 */
	@Value("hidden/integration-content")
	private String endpointPath6;

	/**
	 * Test service, on a path whose details are hidden.

 @param  code                 Message code.
 @param  content              Message content.
 @throws IntegrationException Exception.

	 * @throws BusinessException Any expected errors.
	 */
	
	public void hiddenIntegrationExceptionWithContentService(
java.lang.String code,
java.lang.String content
			) throws BusinessException {
		// Operation parameters.
		String endpointPath = endpointPath6;
		endpointPath = (StringUtils.isBlank(endpointPath) || endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath);
		StringBuilder pathAndQuery = new StringBuilder(this.getPath() + endpointPath + "?");
		final HttpMethod method = HttpMethod.POST;
		final MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
		Object body = null;
		final Map<String, Object> uriParameters = new HashMap<>();
		final MultiValueMap<String, Object> partParameters = new LinkedMultiValueMap<>();
		final ParameterizedTypeReference<?> returnType =
				new ParameterizedTypeReference<Void>() {};
		// Adds the content type headers.
		GenericRestServiceClient.addContentTypeHeaders(headers,
MediaType.APPLICATION_JSON_VALUE);
		// If the parameter is an array.
		if (code != null && code.getClass().isArray()) {
			// For each item.
			java.util.List codes = java.util.Arrays.asList(code);
			for (Integer parameterItemIndex = 0; parameterItemIndex < codes.size(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("code" + parameterItemIndex, codes.get(parameterItemIndex));
				pathAndQuery.append("code={code" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is a collection.
		else if (code != null && java.lang.Iterable.class.isAssignableFrom(code.getClass())) {
			// For each item.
			java.util.Iterator codes = ((java.lang.Iterable)(java.lang.Object) code).iterator();
			for (Integer parameterItemIndex = 0; codes.hasNext(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("code" + parameterItemIndex, codes.next());
				pathAndQuery.append("code={code" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is not a collection nor an array.
		else if (code != null) {
			// Adds the URI parameter to the map.
			uriParameters.put("code", code);
			pathAndQuery.append("code={code}&");
		}
		// If the parameter is an array.
		if (content != null && content.getClass().isArray()) {
			// For each item.
			java.util.List contents = java.util.Arrays.asList(content);
			for (Integer parameterItemIndex = 0; parameterItemIndex < contents.size(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("content" + parameterItemIndex, contents.get(parameterItemIndex));
				pathAndQuery.append("content={content" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is a collection.
		else if (content != null && java.lang.Iterable.class.isAssignableFrom(content.getClass())) {
			// For each item.
			java.util.Iterator contents = ((java.lang.Iterable)(java.lang.Object) content).iterator();
			for (Integer parameterItemIndex = 0; contents.hasNext(); parameterItemIndex++) {
				// Adds the URI parameter to the map.
				uriParameters.put("content" + parameterItemIndex, contents.next());
				pathAndQuery.append("content={content" + parameterItemIndex + "}&");
			}
		}
		// If the parameter is not a collection nor an array.
		else if (content != null) {
			// Adds the URI parameter to the map.
			uriParameters.put("content", content);
			pathAndQuery.append("content={content}&");
		}
		// Executes the operation (failing over the endpoints) and returns the response.
this.serviceClient.executeOperation(this.getEndpoints(), pathAndQuery.toString(), method, headers,
				partParameters.isEmpty() ? body : partParameters,
				uriParameters, returnType, null,
				(this.readTimeoutSeconds == null ? null : java.time.Duration.ofSeconds(this.readTimeoutSeconds)), "ExceptionHandlerServiceClient");
				
	}
	

	/**
	 * Endpoint for the operation.
	 */
	@Value("hidden/class-cast")
	private String endpointPath7;

	/**
	 * Test service, on a path whose details are hidden.

 @return Never returns.

	 * @throws BusinessException Any expected errors.
	 */
	
	public java.lang.String hiddenClassCastExceptionService(

			) throws BusinessException {
		// Operation parameters.
		String endpointPath = endpointPath7;
		endpointPath = (StringUtils.isBlank(endpointPath) || endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath);
		StringBuilder pathAndQuery = new StringBuilder(this.getPath() + endpointPath + "?");
		final HttpMethod method = HttpMethod.POST;
		final MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
		Object body = null;
		final Map<String, Object> uriParameters = new HashMap<>();
		final MultiValueMap<String, Object> partParameters = new LinkedMultiValueMap<>();
		final ParameterizedTypeReference<java.lang.String> returnType =
				new ParameterizedTypeReference<java.lang.String>() {};
		// Adds the content type headers.
		GenericRestServiceClient.addContentTypeHeaders(headers,
MediaType.APPLICATION_JSON_VALUE);
		// Executes the operation (failing over the endpoints) and returns the response.
return this.serviceClient.executeOperation(this.getEndpoints(), pathAndQuery.toString(), method, headers,
				partParameters.isEmpty() ? body : partParameters,
				uriParameters, returnType, null,
				(this.readTimeoutSeconds == null ? null : java.time.Duration.ofSeconds(this.readTimeoutSeconds)), "ExceptionHandlerServiceClient").getBody();
				
	}
	

	/**
	 * Endpoint for the operation.
	 */
	@Value("{partner}/hidden-receive")
	private String endpointPath8;

	/**
	 * Test service, on paths whose details are hidden by a single-segment
 wildcard pattern.

 @param  partner Partner.
 @return         Never returns.

	 * @throws BusinessException Any expected errors.
	 */
	
	public java.lang.String hiddenReceiveClassCastExceptionService(
java.lang.String partner
			) throws BusinessException {
		// Operation parameters.
		String endpointPath = endpointPath8;
		endpointPath = (StringUtils.isBlank(endpointPath) || endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath);
		StringBuilder pathAndQuery = new StringBuilder(this.getPath() + endpointPath + "?");
		final HttpMethod method = HttpMethod.POST;
		final MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
		Object body = null;
		final Map<String, Object> uriParameters = new HashMap<>();
		final MultiValueMap<String, Object> partParameters = new LinkedMultiValueMap<>();
		final ParameterizedTypeReference<java.lang.String> returnType =
				new ParameterizedTypeReference<java.lang.String>() {};
		// Adds the content type headers.
		GenericRestServiceClient.addContentTypeHeaders(headers,
MediaType.APPLICATION_JSON_VALUE);
		// Adds the path parameter to the map.
		pathAndQuery = new StringBuilder(pathAndQuery.toString().replace("{partner}", Objects.toString(partner)));
		// Executes the operation (failing over the endpoints) and returns the response.
return this.serviceClient.executeOperation(this.getEndpoints(), pathAndQuery.toString(), method, headers,
				partParameters.isEmpty() ? body : partParameters,
				uriParameters, returnType, null,
				(this.readTimeoutSeconds == null ? null : java.time.Duration.ofSeconds(this.readTimeoutSeconds)), "ExceptionHandlerServiceClient").getBody();
				
	}
	

	/**
	 * Endpoint for the operation.
	 */
	@Value("constraint-violation")
	private String endpointPath9;

	/**
	 * Test service.

 @param object Test object.

	 * @throws BusinessException Any expected errors.
	 */
	
	public void constraintViolationExceptionService(
org.coldis.library.test.service.exception.ExceptionTestClass object
			) throws BusinessException {
		// Operation parameters.
		String endpointPath = endpointPath9;
		endpointPath = (StringUtils.isBlank(endpointPath) || endpointPath.startsWith("/") ? endpointPath : "/" + endpointPath);
		StringBuilder pathAndQuery = new StringBuilder(this.getPath() + endpointPath + "?");
		final HttpMethod method = HttpMethod.POST;
		final MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
		Object body = null;
		final Map<String, Object> uriParameters = new HashMap<>();
		final MultiValueMap<String, Object> partParameters = new LinkedMultiValueMap<>();
		final ParameterizedTypeReference<?> returnType =
				new ParameterizedTypeReference<Void>() {};
		// Adds the content type headers.
		GenericRestServiceClient.addContentTypeHeaders(headers,
MediaType.APPLICATION_JSON_VALUE);
		// Sets the operation body.
		body = object;
		// Executes the operation (failing over the endpoints) and returns the response.
this.serviceClient.executeOperation(this.getEndpoints(), pathAndQuery.toString(), method, headers,
				partParameters.isEmpty() ? body : partParameters,
				uriParameters, returnType, null,
				(this.readTimeoutSeconds == null ? null : java.time.Duration.ofSeconds(this.readTimeoutSeconds)), "ExceptionHandlerServiceClient");
				
	}
	

}