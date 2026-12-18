package gov.nih.nci.hpc.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import gov.nih.nci.hpc.dto.security.HpcUserDTO;
import gov.nih.nci.hpc.web.controller.HpcEditSearchController;
import gov.nih.nci.hpc.web.controller.HpcSearchCriteriaController;
import gov.nih.nci.hpc.web.model.HpcSaveSearch;
import gov.nih.nci.hpc.web.model.HpcSearch;
import gov.nih.nci.hpc.web.model.HpcSearchSnapshot;

class HpcSearchRecoveryTests {
	private final HpcEditSearchController editController = new HpcEditSearchController();
	private final HpcSearchCriteriaController criteriaController = new HpcSearchCriteriaController();

	private MockHttpSession session() {
		MockHttpSession session = new MockHttpSession();
		session.setAttribute("hpcUser", new HpcUserDTO());
		session.setAttribute("hpcUserId", "user-a");
		return session;
	}

	private HpcSearchSnapshot snapshot() {
		HpcSearch search = new HpcSearch();
		search.setAttrName(new String[] { "name" });
		search.setUserKey("not-saved");
		search.setDecryptRequested(true);
		HpcSearchSnapshot snapshot = new HpcSearchSnapshot();
		snapshot.setUserId("user-a");
		snapshot.setSearchId("tab-a");
		snapshot.setCriteriaName("saved-search");
		snapshot.setSearch(search);
		return snapshot;
	}

	@Test
	void rejectsAnotherUsersSnapshotWithoutChangingSession() {
		MockHttpSession session = session();
		HpcSearchSnapshot snapshot = snapshot();
		snapshot.setUserId("user-b");
		assertEquals(HttpStatus.FORBIDDEN, editController.restore(snapshot, session).getStatusCode());
		assertNull(session.getAttribute("hpcSearch"));
	}

	@Test
	void restoresSearchIdentityAndSavedSearchWithoutKey() {
		MockHttpSession session = session();
		HpcSearchSnapshot snapshot = snapshot();
		assertEquals(HttpStatus.NO_CONTENT, editController.restore(snapshot, session).getStatusCode());
		assertSame(snapshot.getSearch(), session.getAttribute("hpcSearch"));
		assertNull(snapshot.getSearch().getUserKey());
		assertEquals("tab-a", session.getAttribute("hpcSearchId"));
		assertEquals("saved-search", ((HpcSaveSearch) session.getAttribute("hpcSaveSearch")).getCriteriaName());
	}

	@Test
	void mismatchedTabRestoresInsteadOfUsingSessionSearch() {
		MockHttpSession session = session();
		editController.restore(snapshot(), session);
		HpcSearch search = new HpcSearch();
		assertEquals("editsearchrestore", editController.home(null, null, "tab-b", false,
				new ExtendedModelMap(), new BeanPropertyBindingResult(search, "hpcSearch"), session,
				new MockHttpServletRequest()));
		assertEquals("editsearchrestore", criteriaController.results(null, false, "tab-b", true,
				new ExtendedModelMap(), new BeanPropertyBindingResult(search, "hpcSearch"), session,
				new MockHttpServletRequest(), new RedirectAttributesModelMap()));
	}

	@Test
	void changedUserCannotReusePreviousUsersSessionSearch() {
		MockHttpSession session = session();
		editController.restore(snapshot(), session);
		session.setAttribute("hpcUserId", "user-b");
		HpcSearch search = new HpcSearch();
		assertEquals("editsearchrestore", editController.home(null, null, "tab-a", false,
				new ExtendedModelMap(), new BeanPropertyBindingResult(search, "hpcSearch"), session,
				new MockHttpServletRequest()));
		assertEquals("editsearchrestore", criteriaController.results(null, false, "tab-a", true,
				new ExtendedModelMap(), new BeanPropertyBindingResult(search, "hpcSearch"), session,
				new MockHttpServletRequest(), new RedirectAttributesModelMap()));
		assertEquals("editsearchrestore", editController.home(null, null, null, false,
				new ExtendedModelMap(), new BeanPropertyBindingResult(search, "hpcSearch"), session,
				new MockHttpServletRequest()));
		assertEquals("editsearchrestore", criteriaController.results(null, false, null, true,
				new ExtendedModelMap(), new BeanPropertyBindingResult(search, "hpcSearch"), session,
				new MockHttpServletRequest(), new RedirectAttributesModelMap()));
	}

	@Test
	void restoredDecryptionRequestRequiresKeyEvenWithoutEncryptedPredicates() {
		MockHttpSession session = session();
		editController.restore(snapshot(), session);
		assertEquals("redirect:/editSearch", criteriaController.results(null, true, "tab-a", false,
				new ExtendedModelMap(), new BeanPropertyBindingResult(new HpcSearch(), "hpcSearch"), session,
				new MockHttpServletRequest(), new RedirectAttributesModelMap()));
	}

	@Test
	void exportRequiresKeyForRestoredEncryptedSearch() {
		MockHttpSession session = session();
		session.setAttribute("hpcSearchId", "search-a");
		HpcSearch search = new HpcSearch();
		search.setAttrName(new String[] { "name" });
		search.setEncrypted(new boolean[] { true });
		assertEquals("redirect:/editSearch?searchId=search-a",
				criteriaController.export(search, new ExtendedModelMap(), session,
						new MockHttpServletRequest(), new MockHttpServletResponse()));
	}
}
