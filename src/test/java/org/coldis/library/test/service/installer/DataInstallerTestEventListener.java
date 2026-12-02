package org.coldis.library.test.service.installer;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
	 * Whether the listener throws after recording an event (to test that a failing listener does not affect the
	 * installation).
	 */
	private static volatile boolean failing;

	/**
	 * Events received.
	 */
	private final List<DataSetInstallationEvent> events = new CopyOnWriteArrayList<>();

	/**
	 * When each event was received ({@link System#nanoTime()}).
	 */
	private final Map<DataSetInstallationEvent, Long> receivedAt = new ConcurrentHashMap<>();

	/**
	 * Receives an event.
	 *
	 * @param event The event.
	 */
	@EventListener
	public void onInstallation(
			final DataSetInstallationEvent event) {
		this.receivedAt.put(event, System.nanoTime());
		this.events.add(event);
		if (DataInstallerTestEventListener.failing) {
			throw new IllegalStateException("Listener failure (test).");
		}
	}

	/**
	 * Sets whether the listener throws after recording an event.
	 *
	 * @param failing Whether it throws.
	 */
	public static void setFailing(
			final boolean failing) {
		DataInstallerTestEventListener.failing = failing;
	}

	/**
	 * Forgets every event.
	 */
	public void clearAll() {
		this.events.clear();
		this.receivedAt.clear();
	}

	/**
	 * Gets when an event was received.
	 *
	 * @param  event The event.
	 * @return       When it was received ({@link System#nanoTime()}).
	 */
	public long getReceivedAt(
			final DataSetInstallationEvent event) {
		return this.receivedAt.get(event);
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
