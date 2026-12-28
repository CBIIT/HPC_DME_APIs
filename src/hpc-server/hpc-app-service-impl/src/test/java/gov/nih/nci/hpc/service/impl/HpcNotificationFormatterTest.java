package gov.nih.nci.hpc.service.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import gov.nih.nci.hpc.domain.notification.HpcEventPayloadEntry;
import gov.nih.nci.hpc.domain.notification.HpcEventType;
import gov.nih.nci.hpc.exception.HpcException;

public class HpcNotificationFormatterTest {

	private static final String BASE_UI_URL = "https://dme.example.com";

	/*
	 * Test Case: A download failed event with failed items that can be retried.
	 * Expected: The notification includes the items counts, and the retry instructions with a link to the Task
	 * Details page.
	 */
	@Test
	public void testFormatText_DownloadFailedWithItems() throws HpcException {
		List<HpcEventPayloadEntry> payloadEntries = downloadFailedPayloadEntries();
		payloadEntries.add(createPayloadEntry("DOWNLOAD_ITEMS_COMPLETED", "459"));
		payloadEntries.add(createPayloadEntry("DOWNLOAD_ITEMS_TOTAL", "460"));
		payloadEntries.add(createPayloadEntry("DOWNLOAD_ITEMS_FAILED", "1"));
		payloadEntries.add(createPayloadEntry("DOWNLOAD_ITEMS_FAILED_UNIT", "file"));

		String text = createFormatter().formatText(HpcEventType.DATA_TRANSFER_DOWNLOAD_FAILED, null, payloadEntries);

		assertTrue(text.startsWith("Your download request failed. "
				+ "You can retry the failed files using the <b>&#8635;</b> (retry) icon on the <a href=\"" + BASE_UI_URL
				+ "/downloadtask?taskId=task-id&type=COLLECTION\">Task Details</a> page.<br/><br/>Destination type: "),
				text);
		assertTrue(text.endsWith("<br/><br/>459 items downloaded successfully out of 460. 1 file failed."), text);
		assertFalse(text.contains("Reason:"), text);
	}

	/*
	 * Test Case: A download failed event without failed items counts (e.g. a single file download failure).
	 * Expected: The existing notification (with the failure reason, and w/o retry instructions) is used.
	 */
	@Test
	public void testFormatText_DownloadFailedWithoutItems() throws HpcException {
		String text = createFormatter().formatText(HpcEventType.DATA_TRANSFER_DOWNLOAD_FAILED, null,
				downloadFailedPayloadEntries());

		assertTrue(text.contains("Reason: Transfer failed"), text);
		assertFalse(text.contains("Task Details"), text);
	}

	/**
	 * Create a notification formatter using the notification formats bundled with the application.
	 *
	 * @return The notification formatter.
	 * @throws HpcException on failure to load the notification formats.
	 */
	private HpcNotificationFormatter createFormatter() throws HpcException {
		return new HpcNotificationFormatter("classpath:notificationFormats.json", BASE_UI_URL);
	}

	/**
	 * Build the payload entries of a collection download failed event.
	 *
	 * @return The payload entries.
	 */
	private List<HpcEventPayloadEntry> downloadFailedPayloadEntries() {
		List<HpcEventPayloadEntry> payloadEntries = new ArrayList<>();
		payloadEntries.add(createPayloadEntry("DOWNLOAD_TASK_ID", "task-id"));
		payloadEntries.add(createPayloadEntry("DOWNLOAD_TASK_TYPE", "Collection"));
		payloadEntries.add(createPayloadEntry("DOWNLOAD_TASK_TYPE_CODE", "COLLECTION"));
		payloadEntries.add(createPayloadEntry("DOWNLOAD_TASK_RESULT", "failed"));
		payloadEntries.add(createPayloadEntry("DATA_OBJECT_PATH", "/collection/path"));
		payloadEntries.add(createPayloadEntry("ERROR_MESSAGE", "Transfer failed"));
		return payloadEntries;
	}

	/**
	 * Build an event payload entry.
	 *
	 * @param attribute The payload entry attribute.
	 * @param value     The payload entry value.
	 * @return The payload entry.
	 */
	private HpcEventPayloadEntry createPayloadEntry(String attribute, String value) {
		HpcEventPayloadEntry payloadEntry = new HpcEventPayloadEntry();
		payloadEntry.setAttribute(attribute);
		payloadEntry.setValue(value);
		return payloadEntry;
	}
}
