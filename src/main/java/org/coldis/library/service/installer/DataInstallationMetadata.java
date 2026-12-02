package org.coldis.library.service.installer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Data installation metadata.
 */
public class DataInstallationMetadata {

	/**
	 * If installation should happen asynchronously.
	 */
	private boolean asynchronously;

	/**
	 * Service client bean.
	 */
	private String serviceClientBean;

	/**
	 * Service operation URL.
	 */
	private String serviceOperationUrl = "";

	/**
	 * Id properties.
	 */
	private String[] idProperties = { "id" };

	/**
	 * Service search properties use strategy.
	 */
	private DataInstallerSearchStrategy idPropertiesStrategy = DataInstallerSearchStrategy.PATH;

	/**
	 * Search properties.
	 */
	private String[] searchProperties = { "id" };

	/**
	 * Service search properties use strategy.
	 */
	private DataInstallerSearchStrategy searchPropertiesStrategy = DataInstallerSearchStrategy.PATH;

	/**
	 * Search operation path (after the service operation URL). With placeholders ("{property}", e.g.
	 * "{code}/code"), a template: each placeholder is replaced with that property of the data object,
	 * and the search properties (and their strategy) are not used. A placeholder naming a property the
	 * data object does not have (or has as null) fails the data set: nothing is installed from it.
	 */
	private String searchOperationPath = "";

	/**
	 * If any existent object should not be updated.
	 */
	private Boolean createOnly = false;

	/**
	 * Data to be installed.
	 */
	private List<Map<String, Object>> data;

	/**
	 * Property holding each object's version (a number). When set, an existing object is updated only when the
	 * data set's version is newer than the existing one; with the same version it is kept as is, and with an
	 * older one it is kept and reported as outdated. An object of the data set without a version fails.
	 */
	private String versionProperty;

	/**
	 * What to do about other instances installing the same data set (<code>null</code> for the
	 * <code>org.coldis.configuration.data-installer-lock</code> default).
	 */
	private DataInstallerLockBehavior lockBehavior;

	/**
	 * Gets the asynchronously.
	 *
	 * @return The asynchronously.
	 */
	public boolean getAsynchronously() {
		return this.asynchronously;
	}

	/**
	 * Sets the asynchronously.
	 *
	 * @param asynchronously New asynchronously.
	 */
	public void setAsynchronously(
			final boolean asynchronously) {
		this.asynchronously = asynchronously;
	}

	/**
	 * Gets the serviceClientBean.
	 *
	 * @return The serviceClientBean.
	 */
	public String getServiceClientBean() {
		return this.serviceClientBean;
	}

	/**
	 * Sets the serviceClientBean.
	 *
	 * @param serviceClientBean New serviceClientBean.
	 */
	public void setServiceClientBean(
			final String serviceClientBean) {
		this.serviceClientBean = serviceClientBean;
	}

	/**
	 * Gets the service operation URL.
	 *
	 * @return The service operation URL.
	 */
	public String getServiceOperationUrl() {
		return this.serviceOperationUrl;
	}

	/**
	 * Sets the service operation URL.
	 *
	 * @param serviceOperationUrl New service operation URL.
	 */
	public void setServiceOperationUrl(
			final String serviceOperationUrl) {
		this.serviceOperationUrl = serviceOperationUrl;
	}

	/**
	 * Gets the id properties.
	 *
	 * @return The id properties.
	 */
	public String[] getIdProperties() {
		return this.idProperties;
	}

	/**
	 * Sets the id properties.
	 *
	 * @param idProperties New id properties.
	 */
	public void setIdProperties(
			final String[] idProperties) {
		this.idProperties = idProperties;
	}

	/**
	 * Gets the id properties strategy.
	 *
	 * @return The id properties strategy.
	 */
	public DataInstallerSearchStrategy getIdPropertiesStrategy() {
		return this.idPropertiesStrategy;
	}

	/**
	 * Sets the id properties strategy.
	 *
	 * @param idPropertiesStrategy New id properties strategy.
	 */
	public void setIdPropertiesStrategy(
			final DataInstallerSearchStrategy idPropertiesStrategy) {
		this.idPropertiesStrategy = idPropertiesStrategy;
	}

	/**
	 * Gets the search properties.
	 *
	 * @return The search properties.
	 */
	public String[] getSearchProperties() {
		return this.searchProperties;
	}

	/**
	 * Sets the search properties.
	 *
	 * @param searchProperties New search properties.
	 */
	public void setSearchProperties(
			final String[] searchProperties) {
		this.searchProperties = searchProperties;
	}

	/**
	 * Gets the search properties strategy.
	 *
	 * @return The search properties strategy.
	 */
	public DataInstallerSearchStrategy getSearchPropertiesStrategy() {
		return this.searchPropertiesStrategy;
	}

	/**
	 * Sets the search properties strategy.
	 *
	 * @param searchPropertiesStrategy New search properties strategy.
	 */
	public void setSearchPropertiesStrategy(
			final DataInstallerSearchStrategy searchPropertiesStrategy) {
		this.searchPropertiesStrategy = searchPropertiesStrategy;
	}

	/**
	 * Gets the search operation path.
	 *
	 * @return The search operation path.
	 */
	public String getSearchOperationPath() {
		return this.searchOperationPath;
	}

	/**
	 * Sets the search operation path.
	 *
	 * @param searchOperationPath New search operation path.
	 */
	public void setSearchOperationPath(
			final String searchOperationPath) {
		this.searchOperationPath = searchOperationPath;
	}

	/**
	 * Gets the data.
	 *
	 * @return The data.
	 */
	public List<Map<String, Object>> getData() {
		// Makes sure the list is initialized.
		this.data = this.data == null ? new ArrayList<>() : this.data;
		// Returns the list.
		return this.data;
	}

	/**
	 * Sets the data.
	 *
	 * @param data New data.
	 */
	public void setData(
			final List<Map<String, Object>> data) {
		this.data = data;
	}

	/**
	 * Gets the createOnly.
	 *
	 * @return The createOnly.
	 */
	public Boolean getCreateOnly() {
		return this.createOnly;
	}

	/**
	 * Sets the createOnly.
	 *
	 * @param createOnly New createOnly.
	 */
	public void setCreateOnly(
			final Boolean createOnly) {
		this.createOnly = createOnly;
	}

	/**
	 * Gets the version property.
	 *
	 * @return The version property.
	 */
	public String getVersionProperty() {
		return this.versionProperty;
	}

	/**
	 * Sets the version property.
	 *
	 * @param versionProperty New version property.
	 */
	public void setVersionProperty(
			final String versionProperty) {
		this.versionProperty = versionProperty;
	}

	/**
	 * Gets the lock behavior.
	 *
	 * @return The lock behavior (<code>null</code> for the default).
	 */
	public DataInstallerLockBehavior getLockBehavior() {
		return this.lockBehavior;
	}

	/**
	 * Sets the lock behavior.
	 *
	 * @param lockBehavior New lock behavior.
	 */
	public void setLockBehavior(
			final DataInstallerLockBehavior lockBehavior) {
		this.lockBehavior = lockBehavior;
	}

	/**
	 * @see java.lang.Object#hashCode()
	 */
	@Override
	public int hashCode() {
		final int prime = 31;
		int result = 1;
		result = (prime * result) + Arrays.hashCode(this.idProperties);
		result = (prime * result) + Arrays.hashCode(this.searchProperties);
		result = (prime * result) + Objects.hash(this.asynchronously, this.createOnly, this.data, this.idPropertiesStrategy, this.lockBehavior, this.searchOperationPath,
				this.searchPropertiesStrategy, this.serviceClientBean, this.serviceOperationUrl, this.versionProperty);
		return result;
	}

	/**
	 * @see java.lang.Object#equals(java.lang.Object)
	 */
	@Override
	public boolean equals(
			final Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof DataInstallationMetadata)) {
			return false;
		}
		final DataInstallationMetadata other = (DataInstallationMetadata) obj;
		return Objects.equals(this.asynchronously, other.asynchronously) && Objects.equals(this.createOnly, other.createOnly)
				&& Objects.equals(this.data, other.data) && Arrays.equals(this.idProperties, other.idProperties)
				&& (this.idPropertiesStrategy == other.idPropertiesStrategy) && Objects.equals(this.searchOperationPath, other.searchOperationPath)
				&& Arrays.equals(this.searchProperties, other.searchProperties) && (this.searchPropertiesStrategy == other.searchPropertiesStrategy)
				&& Objects.equals(this.serviceClientBean, other.serviceClientBean) && Objects.equals(this.serviceOperationUrl, other.serviceOperationUrl)
				&& (this.lockBehavior == other.lockBehavior) && Objects.equals(this.versionProperty, other.versionProperty);
	}

}
