package gov.nih.nci.hpc.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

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
	void renderedSnapshotRedactsEncryptedValuesWithoutChangingSearch() {
		HpcSearch search = new HpcSearch();
		search.setAttrValue(new String[] { "public-value", "private-value", "other-value" });
		search.setEncrypted(new boolean[] { false, true });

		ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
		resolver.setPrefix("templates/");
		resolver.setSuffix(".html");
		resolver.setTemplateMode("HTML");
		SpringTemplateEngine engine = new SpringTemplateEngine();
		engine.setTemplateResolver(resolver);
		Context context = new Context();
		context.setVariable("session", Map.of("hpcSearch", search, "hpcUserId", "user-a",
				"hpcSearchId", "tab-a", "hpcSaveSearch", new HpcSaveSearch()));

		String html = engine.process("editsearchcriteria", Set.of("save"), context);
		assertFalse(html.contains("private-value"));
		assertTrue(html.contains("attrValue: [\"public-value\",\"\",\"other-value\"]"));
		assertEquals("private-value", search.getAttrValue()[1]);
	}

	@Test
	void snapshotHandlesMissingOrLongerEncryptionFlags() {
		HpcSearch search = new HpcSearch();
		assertNull(search.snapshotAttrValues());
		search.setAttrValue(new String[] { "value" });
		assertEquals("value", search.snapshotAttrValues()[0]);
		search.setEncrypted(new boolean[] { true, true });
		assertEquals("", search.snapshotAttrValues()[0]);
		assertEquals("value", search.getAttrValue()[0]);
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
