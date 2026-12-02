package org.coldis.library.test.service.installer;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.coldis.library.service.installer.DataSetInstallationEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Collects the data set installation events.
 */
@Component
public class DataInstallerTestEventListener {

	/**
	 * Events received.
	 */
	private final List<DataSetInstallationEvent> events = new CopyOnWriteArrayList<>();

	/**
	 * Receives an event.
	 *
	 * @param event The event.
	 */
	@EventListener
	public void onInstallation(
			final DataSetInstallationEvent event) {
		this.events.add(event);
	}

	/**
	 * Gets the events of a data set, in order.
	 *
	 * @param  dataSetName The data set name.
	 * @return             Its events.
	 */
	public List<DataSetInstallationEvent> getEvents(
			final String dataSetName) {
		return this.events.stream().filter(event -> dataSetName.equals(event.dataSetName())).toList();
	}

	/**
	 * Forgets the events of a data set.
	 *
	 * @param dataSetName The data set name.
	 */
	public void clear(
			final String dataSetName) {
		this.events.removeIf(event -> dataSetName.equals(event.dataSetName()));
	}

}
