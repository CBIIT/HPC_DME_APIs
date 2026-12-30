/**
 * HpcDataOwnerResolverTest.java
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.investigator.HpcInvestigatorName;
import gov.nih.nci.hpc.exception.HpcException;

/** Unit tests of {@link HpcDataOwnerResolver}. */
public class HpcDataOwnerResolverTest {

	private HpcInvestigatorNameCache cache;
	private HpcDataOwnerResolver resolver;

	private static HpcInvestigatorName investigator(String nedId, String firstName, String lastName,
			String adFirstName, String adLastName) {
		return investigator(nedId, firstName, lastName, adFirstName, adLastName, true);
	}

	private static HpcInvestigatorName investigator(String nedId, String firstName, String lastName,
			String adFirstName, String adLastName, boolean active) {
		HpcInvestigatorName name = new HpcInvestigatorName();
		name.setNedId(nedId);
		name.setFirstName(firstName);
		name.setLastName(lastName);
		name.setAdFirstName(adFirstName);
		name.setAdLastName(adLastName);
		name.setActive(active);
		return name;
	}

	@BeforeEach
	void setUp() throws Exception {
		cache = mock(HpcInvestigatorNameCache.class);
		List<HpcInvestigatorName> names = Arrays.asList(
				investigator("1", "John", "Smith", "John", "Smith"),
				investigator("2", "Jan", "Van Der Berg", null, null),
				investigator("3", "José", "O'Brien", "Jose", "O'Brien"),
				investigator("4", "Mary", "Smith-Jones", null, null),
				// Table name differs from AD name (AD name is canonical).
				investigator("5", "Bob", "Jones", "Robert", "Jones"),
				// Same name as investigator 1: not ambiguous (same canonical value).
				investigator("6", "John", "Smith", null, null));
		when(cache.getNames()).thenReturn(names);
		resolver = new HpcDataOwnerResolver();
		ReflectionTestUtils.setField(resolver, "investigatorNameCache", cache);
	}

	@ParameterizedTest
	@ValueSource(strings = { "Smith, John", "John Smith", "  smith ,  JOHN ", "SMITH JOHN", "John A. Smith",
			"Smith, John A.", "Smith John A", "Smith, John Jr.", "Dr. John Smith, PhD" })
	void resolvesVariantsOfSmith(String input) throws Exception {
		assertEquals("Smith, John", resolver.resolve(input));
	}

	@Test
	void multiWordSurname() throws Exception {
		assertEquals("Van Der Berg, Jan", resolver.resolve("Jan Van Der Berg"));
		assertEquals("Van Der Berg, Jan", resolver.resolve("Van Der Berg, Jan"));
		assertEquals("Van Der Berg, Jan", resolver.resolve("van der berg jan"));
	}

	@Test
	void accentsAndApostrophes() throws Exception {
		assertEquals("O'Brien, Jose", resolver.resolve("Jose OBrien"));
		assertEquals("O'Brien, Jose", resolver.resolve("O'Brien, José"));
	}

	@Test
	void hyphenatedSurname() throws Exception {
		assertEquals("Smith-Jones, Mary", resolver.resolve("Mary Smith-Jones"));
	}

	@Test
	void canonicalNameUsesAdNameAndMatchesBothVariants() throws Exception {
		assertEquals("Jones, Robert", resolver.resolve("Bob Jones"));
		assertEquals("Jones, Robert", resolver.resolve("Jones, Robert"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "Smith, J", "J Smith", "Smyth, John", "Smith", "John", "Nobody, Here", "", "   ",
			"Smith, John, Extra, More" })
	void rejectsInvalid(String input) {
		HpcException e = assertThrows(HpcException.class, () -> resolver.resolve(input));
		assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, e.getErrorType());
	}

	@Test
	void reloadsOnceOnMissThenSucceeds() throws Exception {
		List<HpcInvestigatorName> before = Arrays.asList(investigator("1", "John", "Smith", null, null));
		List<HpcInvestigatorName> after = Arrays.asList(investigator("1", "John", "Smith", null, null),
				investigator("7", "New", "Person", null, null));
		when(cache.getNames()).thenReturn(before, after);
		when(cache.reloadIfOlderThan(60_000L)).thenReturn(true);

		assertEquals("Person, New", resolver.resolve("New Person"));
		verify(cache).reloadIfOlderThan(60_000L);
	}

	@Test
	void differingCanonicalNamesAreAmbiguous() throws HpcException {
		when(cache.getNames()).thenReturn(Arrays.asList(investigator("1", "John", "Smith", null, null),
				investigator("2", "John", "Smith", "Jonathan", "Smith")));
		// "John Smith" matches both the table name of #2 (canonical "Smith, Jonathan")
		// and #1 (canonical "Smith, John").
		assertThrows(HpcException.class, () -> resolver.resolve("John Smith"));
	}

	private void useInvestigatorsWithInactive() throws HpcException {
		when(cache.getNames()).thenReturn(Arrays.asList(investigator("1", "John", "Smith", null, null),
				investigator("8", "Gone", "Person", "Gone", "Person", false),
				// Same name, one inactive and one active: the active one wins.
				investigator("9", "Pat", "Twin", null, null, false),
				investigator("10", "Pat", "Twin", null, null, true)));
	}

	@Test
	void inactiveInvestigatorIsRejectedWithDistinctMessage() throws HpcException {
		useInvestigatorsWithInactive();
		HpcException e = assertThrows(HpcException.class, () -> resolver.resolve("Gone Person"));
		assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, e.getErrorType());
		assertTrue(e.getMessage().contains("no longer active"));
	}

	@Test
	void inactiveInvestigatorIsRejectedWhenDifferentFromExisting() throws HpcException {
		useInvestigatorsWithInactive();
		assertThrows(HpcException.class, () -> resolver.resolve("Gone Person", "Smith, John"));
	}

	@Test
	void inactiveInvestigatorIsAllowedWhenSameAsExistingValue() throws Exception {
		useInvestigatorsWithInactive();
		// Same owner re-submitted in a different format.
		assertEquals("Person, Gone", resolver.resolve("Gone Person", "Person, Gone"));
	}

	@Test
	void activeInvestigatorWinsOverInactiveWithSameName() throws Exception {
		useInvestigatorsWithInactive();
		assertEquals("Twin, Pat", resolver.resolve("Pat Twin"));
	}

	@Test
	void unknownNameIsStillNotFoundWhenInactiveInvestigatorsExist() throws HpcException {
		useInvestigatorsWithInactive();
		HpcException e = assertThrows(HpcException.class, () -> resolver.resolve("Nobody Here"));
		assertTrue(e.getMessage().contains("registered investigator"));
	}
}
