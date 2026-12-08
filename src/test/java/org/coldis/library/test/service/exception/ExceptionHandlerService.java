package org.coldis.library.test.service.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import org.coldis.library.exception.BusinessException;
import org.coldis.library.exception.IntegrationException;
import org.coldis.library.helper.ExtendedValidator;
import org.coldis.library.model.SimpleMessage;
import org.coldis.library.service.client.generator.ServiceClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exception handler service.
 */
@RestController
@RequestMapping(path = "exception")
@ServiceClient(
		namespace = "org.coldis.library.test.service.exception",
		targetPath = "src/test/java",
		endpoint = "http://localhost:${local.server.port}/exception"
)
public class ExceptionHandlerService {

	/**
	 * Extended validator.
	 */
	@Autowired
	private ExtendedValidator extendedValidator;

	/**
	 * Test service.
	 *
	 * @param  code              Message code.
	 * @param  parameters        Parameters.
	 * @throws BusinessException Exception.
	 */
	@RequestMapping(
			path = "business",
			method = RequestMethod.POST
	)
	public void businessExceptionService(
			@RequestParam(defaultValue = "error")
			final String code,
			@RequestParam(required = false)
			final Object[] parameters) throws BusinessException {
		throw new BusinessException(new SimpleMessage(code, parameters));
	}

	/**
	 * Test service: a business exception with the given status and no explicit
	 * retry in.
	 *
	 * @param  status            Status code.
	 * @throws BusinessException Exception.
	 */
	@RequestMapping(
			path = "business-status",
			method = RequestMethod.POST
	)
	public void businessExceptionWithStatusService(
			@RequestParam
			final Integer status) throws BusinessException {
		throw new BusinessException(new SimpleMessage("error"), status);
	}

	/**
	 * Test service.
	 *
	 * @param  code                 Message code.
	 * @param  parameters           Parameters.
	 * @throws IntegrationException Exception.
	 */
	@RequestMapping(
			path = "integration",
			method = RequestMethod.POST
	)
	public void integrationExceptionService(
			@RequestParam(defaultValue = "error")
			final String code,
			@RequestParam(required = false)
			final Object[] parameters) throws IntegrationException {
		throw new IntegrationException(new SimpleMessage(code, parameters));
	}

	/**
	 * Test service.
	 *
	 * @param  code                 Message code.
	 * @param  content              Message content.
	 * @throws IntegrationException Exception.
	 */
	@RequestMapping(
			path = "integration-content",
			method = RequestMethod.POST
	)
	public void integrationExceptionWithContentService(
			@RequestParam
			final String code,
			@RequestParam
			final String content) throws IntegrationException {
		throw new IntegrationException(new SimpleMessage(code, content));
	}

	/**
	 * Test service.
	 *
	 * @return Never returns.
	 */
	@RequestMapping(
			path = "class-cast",
			method = RequestMethod.POST
	)
	public String classCastExceptionService() {
		final Object value = new LinkedHashMap<>(Map.of("key", "value"));
		return (String) value;
	}

	/**
	 * Test service, on a path whose details are hidden.
	 *
	 * @param  code                 Message code.
	 * @param  content              Message content.
	 * @throws IntegrationException Exception.
	 */
	@RequestMapping(
			path = "hidden/integration-content",
			method = RequestMethod.POST
	)
	public void hiddenIntegrationExceptionWithContentService(
			@RequestParam
			final String code,
			@RequestParam
			final String content) throws IntegrationException {
		this.integrationExceptionWithContentService(code, content);
	}

	/**
	 * Test service, on a path whose details are hidden.
	 *
	 * @return Never returns.
	 */
	@RequestMapping(
			path = "hidden/class-cast",
			method = RequestMethod.POST
	)
	public String hiddenClassCastExceptionService() {
		return this.classCastExceptionService();
	}

	/**
	 * Test service, on paths whose details are hidden by a single-segment
	 * wildcard pattern.
	 *
	 * @param  partner Partner.
	 * @return         Never returns.
	 */
	@RequestMapping(
			path = "{partner}/hidden-receive",
			method = RequestMethod.POST
	)
	public String hiddenReceiveClassCastExceptionService(
			@PathVariable
			final String partner) {
		return this.classCastExceptionService();
	}

	/**
	 * Test service.
	 *
	 * @param object Test object.
	 */
	@RequestMapping(
			path = "constraint-violation",
			method = RequestMethod.POST
	)
	public void constraintViolationExceptionService(
			@RequestBody
			final ExceptionTestClass object) {
		this.extendedValidator.validateAndThrowViolations(object);
	}

}
