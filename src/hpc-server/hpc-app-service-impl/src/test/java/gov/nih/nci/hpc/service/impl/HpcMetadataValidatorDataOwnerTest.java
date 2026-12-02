/**
 * HpcMetadataValidatorDataOwnerTest.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataEntry;
import gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration;
import gov.nih.nci.hpc.exception.HpcException;

/** Unit tests of the data_owner handling in {@link HpcMetadataValidator}. */
public class HpcMetadataValidatorDataOwnerTest {

	private static final String CONFIG_ID = "TEST";

	private HpcDataOwnerResolver resolver;
	private HpcDataManagementConfiguration config;
	private HpcMetadataValidator validator;

	@BeforeEach
	void setUp() throws Exception {
		resolver = mock(HpcDataOwnerResolver.class);
		when(resolver.resolve(eq("John Smith"), any())).thenReturn("Smith, John");
		when(resolver.resolve(eq("Nobody"), any())).thenThrow(new HpcException("not an investigator",
				HpcErrorType.INVALID_REQUEST_INPUT));

		config = mock(HpcDataManagementConfiguration.class);
		when(config.getCollectionMetadataValidationRules()).thenReturn(new ArrayList<>());
		when(config.getDataObjectMetadataValidationRules()).thenReturn(new ArrayList<>());
		when(config.getRestrictMetadata()).thenReturn(false);
		when(config.getRestrictDataOwner()).thenReturn(true);
		HpcDataManagementConfigurationLocator locator = mock(HpcDataManagementConfigurationLocator.class);
		when(locator.get(CONFIG_ID)).thenReturn(config);

		var constructor = HpcMetadataValidator.class.getDeclaredConstructor();
		constructor.setAccessible(true);
		validator = constructor.newInstance();
		ReflectionTestUtils.setField(validator, "dataManagementConfigurationLocator", locator);
		ReflectionTestUtils.setField(validator, "dataOwnerResolver", resolver);
	}

	private static HpcMetadataEntry entry(String attribute, String value) {
		HpcMetadataEntry entry = new HpcMetadataEntry();
		entry.setAttribute(attribute);
		entry.setValue(value);
		return entry;
	}

	@Test
	void collectionDataOwnerIsStandardized() throws Exception {
		List<HpcMetadataEntry> entries = new ArrayList<>(Arrays.asList(entry("data_owner", "John Smith")));
		validator.validateCollectionMetadata(CONFIG_ID, null, entries, false);
		assertEquals("Smith, John", entries.get(0).getValue());
	}

	@Test
	void dataObjectDataOwnerIsStandardized() throws Exception {
		List<HpcMetadataEntry> entries = new ArrayList<>(Arrays.asList(entry("data_owner", "John Smith")));
		validator.validateDataObjectMetadata(CONFIG_ID, null, entries, "Folder", false);
		assertEquals("Smith, John", entries.get(0).getValue());
	}

	@Test
	void invalidDataOwnerIsRejected() {
		List<HpcMetadataEntry> entries = new ArrayList<>(Arrays.asList(entry("data_owner", "Nobody")));
		HpcException e = assertThrows(HpcException.class,
				() -> validator.validateCollectionMetadata(CONFIG_ID, null, entries, false));
		assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, e.getErrorType());
	}

	@Test
	void deletionIsNotValidated() throws Exception {
		List<HpcMetadataEntry> existing = Arrays.asList(entry("data_owner", "Smith, John"));
		List<HpcMetadataEntry> entries = new ArrayList<>(Arrays.asList(entry("data_owner", "")));
		validator.validateCollectionMetadata(CONFIG_ID, existing, entries, false);
		verify(resolver, never()).resolve(anyString(), any());
	}

	@Test
	void unchangedValueIsNotRevalidated() throws Exception {
		List<HpcMetadataEntry> existing = Arrays.asList(entry("data_owner", "Legacy Owner"));
		List<HpcMetadataEntry> entries = new ArrayList<>(Arrays.asList(entry("data_owner", "Legacy Owner")));
		validator.validateCollectionMetadata(CONFIG_ID, existing, entries, false);
		verify(resolver, never()).resolve(anyString(), any());
		assertEquals("Legacy Owner", entries.get(0).getValue());
	}

	@Test
	void changedFormatOfExistingValueIsStandardized() throws Exception {
		List<HpcMetadataEntry> existing = Arrays.asList(entry("data_owner", "Smith, John"));
		List<HpcMetadataEntry> entries = new ArrayList<>(Arrays.asList(entry("data_owner", "John Smith")));
		validator.validateCollectionMetadata(CONFIG_ID, existing, entries, false);
		assertEquals("Smith, John", entries.get(0).getValue());
	}

	@Test
	void otherAttributesAreUntouched() throws Exception {
		List<HpcMetadataEntry> entries = new ArrayList<>(Arrays.asList(entry("data_curator", "John Smith")));
		validator.validateCollectionMetadata(CONFIG_ID, null, entries, false);
		verify(resolver, never()).resolve(anyString(), any());
		assertEquals("John Smith", entries.get(0).getValue());
	}

	@Test
	void archiveWithRestrictDataOwnerOffLeavesValueUntouched() throws Exception {
		when(config.getRestrictDataOwner()).thenReturn(false);
		List<HpcMetadataEntry> collectionEntries = new ArrayList<>(Arrays.asList(entry("data_owner", "Nobody")));
		validator.validateCollectionMetadata(CONFIG_ID, null, collectionEntries, false);
		List<HpcMetadataEntry> dataObjectEntries = new ArrayList<>(Arrays.asList(entry("data_owner", "John Smith")));
		validator.validateDataObjectMetadata(CONFIG_ID, null, dataObjectEntries, "Folder", false);
		verify(resolver, never()).resolve(anyString(), any());
		assertEquals("Nobody", collectionEntries.get(0).getValue());
		assertEquals("John Smith", dataObjectEntries.get(0).getValue());
	}

	@Test
	void archiveWithNullRestrictDataOwnerLeavesValueUntouched() throws Exception {
		when(config.getRestrictDataOwner()).thenReturn(false);
		List<HpcMetadataEntry> entries = new ArrayList<>(Arrays.asList(entry("data_owner", "Nobody")));
		validator.validateCollectionMetadata(CONFIG_ID, null, entries, false);
		verify(resolver, never()).resolve(anyString(), any());
	}

	@Test
	void existingValueIsPassedToResolver() throws Exception {
		when(resolver.resolve("Gone Person", "Person, Gone")).thenReturn("Person, Gone");
		List<HpcMetadataEntry> existing = Arrays.asList(entry("data_owner", "Person, Gone"));
		List<HpcMetadataEntry> entries = new ArrayList<>(Arrays.asList(entry("data_owner", "Gone Person")));
		validator.validateCollectionMetadata(CONFIG_ID, existing, entries, false);
		assertEquals("Person, Gone", entries.get(0).getValue());
	}
}
