/**
 * HpcSearchCriteriaController.java
 *
 * Copyright SVG, Inc.
 * Copyright Leidos Biomedical Research, Inc
 * 
 * Distributed under the OSI-approved BSD 3-Clause License.
 * See https://ncisvn.nci.nih.gov/svn/HPC_Data_Management/branches/hpc-prototype-dev/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.web.controller;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.TreeMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.ws.rs.core.Response;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.cxf.jaxrs.client.WebClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;


import gov.nih.nci.hpc.domain.datamanagement.HpcDataHierarchy;
import gov.nih.nci.hpc.domain.metadata.HpcCompoundMetadataQuery;
import gov.nih.nci.hpc.domain.metadata.HpcCompoundMetadataQueryOperator;
import gov.nih.nci.hpc.domain.metadata.HpcCompoundMetadataQueryType;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataEntry;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataLevelAttributes;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataQuery;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataQueryAttributeMatch;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataQueryLevelFilter;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataQueryOperator;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataManagementModelDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataManagementRulesDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcDocDataManagementRulesDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcMetadataAttributesListDTO;
import gov.nih.nci.hpc.dto.datasearch.HpcCompoundMetadataQueryDTO;
import gov.nih.nci.hpc.dto.security.HpcGroup;
import gov.nih.nci.hpc.dto.security.HpcGroupListDTO;
import gov.nih.nci.hpc.dto.security.HpcUserDTO;
import gov.nih.nci.hpc.web.model.HpcCompoundQuery;
import gov.nih.nci.hpc.web.model.HpcLogin;
import gov.nih.nci.hpc.web.model.HpcMetadataHierarchy;
import gov.nih.nci.hpc.web.model.HpcSaveSearch;
import gov.nih.nci.hpc.web.model.HpcSearch;
import gov.nih.nci.hpc.web.model.HpcSearchResult;
import gov.nih.nci.hpc.web.util.HpcClientUtil;
import gov.nih.nci.hpc.web.util.HpcCompoundSearchBuilder;
import gov.nih.nci.hpc.web.util.HpcEncryptionUtil;
import gov.nih.nci.hpc.web.util.HpcSearchUtil;

/**
 * <p>
 * Controller to search collections or data file based on search criteria input
 * </p>
 *
 * @author <a href="mailto:Prasad.Konka@nih.gov">Prasad Konka</a>
 * @version $Id$
 */

@Controller
@EnableAutoConfiguration
@RequestMapping("/criteria")
public class HpcSearchCriteriaController extends AbstractHpcController {
	@Value("${gov.nih.nci.hpc.server.collection}")
	private String collectionServiceURL;
	@Value("${gov.nih.nci.hpc.server.search.collection.compound}")
	private String compoundCollectionSearchServiceURL;
	@Value("${gov.nih.nci.hpc.server.search.dataobject.compound}")
	private String compoundDataObjectSearchServiceURL;
	@Value("${gov.nih.nci.hpc.server.dataObject}")
	private String datafileServiceURL;
	@Value("${gov.nih.nci.hpc.server.model}")
	private String modelServiceURL;
	@Value("${gov.nih.nci.hpc.server.metadataattributes}")
	private String hpcMetadataAttrsURL;
	@Value("${gov.nih.nci.hpc.server.user.group}")
    private String userGroupServiceURL;
	@Value("${gov.nih.nci.hpc.fileExportRowsThreshold}")
    private String fileExportRowsThreshold;
	
	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());
	private static Gson gson = new Gson();

	/**
	 * GET action to display criteria page. Populate levels, metadata attributes
	 * and operators to display search page
	 * 
	 * @param q
	 * @param model
	 * @param bindingResult
	 * @param session
	 * @param request
	 * @return
	 */
	@RequestMapping(method = RequestMethod.GET)
	public String home(@RequestBody(required = false) String q, Model model, BindingResult bindingResult,
			HttpSession session, HttpServletRequest request) {
		HpcSearch hpcSearch = new HpcSearch();
		HpcSaveSearch hpcSaveSearch = new HpcSaveSearch();
		hpcSearch.setSearchType("collection");
		model.addAttribute("hpcSearch", hpcSearch);
		model.addAttribute("hpcSaveSearch", hpcSaveSearch);
		session.removeAttribute("compoundQuery");
		session.removeAttribute("hpcSearch");
		session.removeAttribute("hpcSaveSearch");
		session.removeAttribute("namedCompoundQuery");
		String authToken = (String) session.getAttribute("hpcUserToken");
		HpcUserDTO user = (HpcUserDTO) session.getAttribute("hpcUser");
		String userId = (String) session.getAttribute("hpcUserId");
		if (user == null) {
			ObjectError error = new ObjectError("hpcLogin", "Invalid user session!");
			bindingResult.addError(error);
			HpcLogin hpcLogin = new HpcLogin();
			model.addAttribute("hpcLogin", hpcLogin);
			return "redirect:/login?returnPath=criteria";
		}
		
		
		HpcSearchUtil.clearCachedSelectedRows(session);
		logger.info("Getting search criteria for user: " + user.getFirstName() + " " + user.getLastName());
		populateHierarchy(session, model, authToken, user);
		populateMetadata(model, authToken, user, "collection", session);
		populateOperators(model);
		populateLevelOperators(model);
		checkSecGroup(userId, session, model, authToken);
		return "criteria";
	}

	/**
	 * POST action to search for collections or data files by given criteria.
	 * Build simple or complex search criteria based on given input. Parse
	 * complex search equation and build compound search criteria.
	 * 
	 * @param search
	 * @param model
	 * @param bindingResult
	 * @param session
	 * @param request
	 * @param redirectAttrs
	 * @return
	 */
	@RequestMapping(method = RequestMethod.POST)
	public String search(@Valid @ModelAttribute("hpcSearch") HpcSearch search, Model model, BindingResult bindingResult,
			HttpSession session, HttpServletRequest request, RedirectAttributes redirectAttrs) {
		if (search.getActionType() != null && search.getActionType().equals("refresh")) {
			HpcUserDTO user = (HpcUserDTO) session.getAttribute("hpcUser");
			String userId = (String) session.getAttribute("hpcUserId");
			String authToken = (String) session.getAttribute("hpcUserToken");
			populateHierarchy(session, model, authToken, user);
			populateMetadata(model, authToken, user, search.getSearchType(), session);
			populateOperators(model);
			populateLevelOperators(model);
			checkSecGroup(userId, session, model, authToken);
			return "criteria";
		}

		HpcSearch hpcSearch = null;

		if (search == null || (search.getActionType() != null && search.getActionType().equals("pagination"))) {
			HpcSearchUtil.cacheSelectedRows(session, request, model);
			hpcSearch = (HpcSearch) session.getAttribute("hpcSearch");
			if (search == null || hpcSearch == null || (StringUtils.isNotBlank(search.getTabId())
					&& !StringUtils.equals(search.getTabId(), hpcSearch.getTabId()))
					|| StringUtils.isBlank((String) session.getAttribute("hpcUserId"))
					|| !StringUtils.equals((String) session.getAttribute("hpcUserId"), hpcSearch.getUserId())) {
				model.addAttribute("restoreTarget", "/criteria/results?restored=true");
				return "editsearchrestore";
			}
			hpcSearch.setPageNumber(search.getPageNumber());
			hpcSearch.setPageSize(search.getPageSize());
			hpcSearch.setTotalSize(search.getTotalSize());
			hpcSearch.setDeselectedColumns(search.getDeselectedColumns());
			hpcSearch.setGlobalMetadataSearchText(search.getGlobalMetadataSearchText());
			hpcSearch.setSearchPathOrMetadata(search.getSearchPathOrMetadata());
			search = hpcSearch;
		}

		if (hpcSearch == null)
			search.setUserId((String) session.getAttribute("hpcUserId"));
		model.addAttribute("source", "criteria");
		if (StringUtils.isNotBlank(search.getUserKey()))
			search.setDecryptionRequested(true);
		model.addAttribute("pageNumber", search.getPageNumber());
		model.addAttribute("pageSize", search.getPageSize());
		model.addAttribute("totalSize", search.getTotalSize());
		model.addAttribute("deselectedColumns", search.getDeselectedColumns());
		model.addAttribute("fileExportRowsThreshold", fileExportRowsThreshold);
		model.addAttribute("globalMetadataSearchText", search.getGlobalMetadataSearchText());
		model.addAttribute("searchPathOrMetadata", search.getSearchPathOrMetadata());
		boolean success = false;
		try {

			@SuppressWarnings("unchecked")
			Map<String, String> hierarchy = (Map<String, String>) session.getAttribute("hierarchies");

			if ((ArrayUtils.contains(search.getEncrypted(), true) || search.isDecryptionRequested())
					&& StringUtils.isBlank(search.getUserKey())) {
				String message = "Enter the encryption key before searching.";
				bindingResult.addError(new ObjectError("hpcSearch", message));
				model.addAttribute("error", message);
				return "criteria";
			}
			HpcCompoundMetadataQueryDTO compoundQuery = constructCriteria(hierarchy,
					hpcSearch != null ? hpcSearch : search);
			if (search.isDetailed())
				compoundQuery.setDetailedResponse(true);

			logger.debug("The compoundQuery is: " + gson.toJson(compoundQuery));
			String authToken = (String) session.getAttribute("hpcUserToken");
			String serviceURL = compoundDataObjectSearchServiceURL;
			if (search.getSearchType() != null && search.getSearchType().equals("collection"))
				serviceURL = compoundCollectionSearchServiceURL;

			WebClient client = HpcClientUtil.getWebClient(serviceURL, sslCertPath, sslCertPassword);
			client.header("Authorization", "Bearer " + authToken);

			Response restResponse = client.invoke("POST", compoundQuery);
			if (restResponse.getStatus() == 200) {
				HpcSearchUtil.processResponseResults(hpcSearch != null ? hpcSearch : search, restResponse, model, session);
				success = true;
				session.setAttribute("compoundQuery", compoundQuery);
				session.setAttribute("hpcSearch", hpcSearch != null ? hpcSearch : search);
			} else {
				if (search.getGlobalMetadataSearchText() == null || search.getGlobalMetadataSearchText().trim().isEmpty()) {
					String message = "No matching results!";
					ObjectError error = new ObjectError("hpcSearch", message);
					bindingResult.addError(error);
					model.addAttribute("error", message);
					return "criteria";
				} else {
					// Search metadata by text entered on query results page did not return any results
					success = true;
					if (search.getSearchType().equalsIgnoreCase("collection"))
						model.addAttribute("searchType", "collection");
					else
						model.addAttribute("searchType", "datafile");
					model.addAttribute("detailed", "yes");
					model.addAttribute("searchresults", new ArrayList<HpcSearchResult>());
					model.addAttribute("totalCount", 0);
					model.addAttribute("currentPageSize", search.getPageSize());
					model.addAttribute("totalPages", 0);
					session.setAttribute("hpcSearch", search);
				}
			}
		} catch (Exception e) {
			log.error("Failed to search: ", e);
			ObjectError error = new ObjectError("hpcLogin", "Failed to search: " + e.getMessage());
			bindingResult.addError(error);
			model.addAttribute("error", "Failed to search due to: " + e.getMessage());
			return "criteria";
		} finally {
			if (!success) {
				HpcUserDTO user = (HpcUserDTO) session.getAttribute("hpcUser");
				String authToken = (String) session.getAttribute("hpcUserToken");
				String userId = (String) session.getAttribute("hpcUserId");
				model.addAttribute("hpcSearch", search);
				populateHierarchy(session, model, authToken, user);
				populateMetadata(model, authToken, user, search.getSearchType(), session);
				populateOperators(model);
				populateLevelOperators(model);
				checkSecGroup(userId, session, model, authToken);
			}
		}

		model.addAttribute("hpcSearch", hpcSearch != null ? hpcSearch : search);
		if (search.getSearchType().equals("collection"))
			return search.isDetailed() ? "collectionsearchresultdetail" : "collectionsearchresult";
		else
			return search.isDetailed() ? "dataobjectsearchresultdetail" : "dataobjectsearchresult";
	}

	/**
	 * GET action to re-run the current search and show its results, e.g. when an action on
	 * the results page lost its request after an SSO re-login. The search is taken from the
	 * user session; if the session no longer has it, the restore view puts back the copy the
	 * results page kept in the browser and comes back here.
	 * 
	 * @param body
	 * @param restored true once the browser copy was submitted (prevents a restore loop)
	 * @param notice   true to tell the user to repeat the action they started
	 * @param model
	 * @param bindingResult
	 * @param session
	 * @param request
	 * @param redirectAttrs
	 * @return
	 */
	@RequestMapping(value = "/results", method = RequestMethod.GET)
	public String results(@RequestBody(required = false) String body,
			@RequestParam(required = false) String tabId,
			@RequestParam(required = false, defaultValue = "false") boolean restored,
			@RequestParam(required = false, defaultValue = "false") boolean notice, Model model,
			BindingResult bindingResult, HttpSession session, HttpServletRequest request,
			RedirectAttributes redirectAttrs) {
		HpcSearch current = (HpcSearch) session.getAttribute("hpcSearch");
		if (current != null && (StringUtils.isBlank((String) session.getAttribute("hpcUserId"))
				|| !StringUtils.equals((String) session.getAttribute("hpcUserId"), current.getUserId())
				|| (StringUtils.isNotBlank(tabId) && !StringUtils.equals(tabId, current.getTabId()))))
			current = null;
		boolean savedSearch = current != null && StringUtils.isNotBlank(current.getQueryName())
				&& current.getAttrValue() == null;
		if (current == null || (!savedSearch && ArrayUtils.isEmpty(current.getAttrName()))) {
			if (restored)
				return "redirect:/criteria";
			model.addAttribute("restoreTarget", "/criteria/results?restored=true" + (notice ? "&notice=true" : ""));
			return "editsearchrestore";
		}

		if (savedSearch) {
			if (notice)
				redirectAttrs.addFlashAttribute("sessionNotice", HpcSearchUtil.SESSION_RENEWED_NOTICE);
			redirectAttrs.addAttribute("queryName", current.getQueryName());
			redirectAttrs.addAttribute("page", current.getPageNumber());
			redirectAttrs.addAttribute("pageSize", current.getPageSize());
			return "redirect:/search";
		}

		if (notice)
			model.addAttribute("sessionNotice", HpcSearchUtil.SESSION_RENEWED_NOTICE);
		HpcSearch page = new HpcSearch();
		page.setActionType("pagination");
		page.setPageNumber(current.getPageNumber());
		page.setPageSize(current.getPageSize());
		page.setTotalSize(current.getTotalSize());
		page.setDeselectedColumns(current.getDeselectedColumns());
		page.setGlobalMetadataSearchText(current.getGlobalMetadataSearchText());
		page.setSearchPathOrMetadata(current.getSearchPathOrMetadata());
		if ((ArrayUtils.contains(current.getEncrypted(), true) || current.isDecryptionRequested())
				&& StringUtils.isBlank(current.getUserKey()))
			return StringUtils.isBlank(current.getTabId()) ? "redirect:/editSearch"
					: "redirect:/editSearch?tabId="
							+ UriUtils.encodeQueryParam(current.getTabId(), StandardCharsets.UTF_8);
		page.setTabId(current.getTabId());
		return search(page, model, bindingResult, session, request, redirectAttrs);
	}

	@RequestMapping(value = "/export", method = { RequestMethod.GET, RequestMethod.POST })
	@SuppressWarnings("unchecked")
	public String export(@Valid @ModelAttribute("hpcSearch") HpcSearch search, Model model, HttpSession session,
			HttpServletRequest request, HttpServletResponse response) {

		HpcSearch hpcSearch = null;
		if (search == null || ArrayUtils.isEmpty(search.getAttrName())
				|| (search.getActionType() != null && search.getActionType().equals("pagination"))) {
			hpcSearch = (HpcSearch) session.getAttribute("hpcSearch");
			if (hpcSearch == null || search == null)
				return HpcSearchUtil.REDIRECT_TO_SEARCH_RESULTS;
			if (StringUtils.isBlank((String) session.getAttribute("hpcUserId"))
					|| !StringUtils.equals((String) session.getAttribute("hpcUserId"), hpcSearch.getUserId())
					|| (StringUtils.isNotBlank(search.getTabId())
							&& !StringUtils.equals(search.getTabId(), hpcSearch.getTabId())))
				return StringUtils.isBlank(search.getTabId()) ? "redirect:/criteria/results"
						: "redirect:/criteria/results?tabId="
								+ UriUtils.encodeQueryParam(search.getTabId(), StandardCharsets.UTF_8);
			HpcSearchUtil.cacheSelectedRows(session, request, model);
			hpcSearch.setPageNumber(search.getPageNumber());
			hpcSearch.setPageSize(search.getPageSize());
			hpcSearch.setDeselectedColumns(search.getDeselectedColumns());
			search = hpcSearch;
		}
		if ((ArrayUtils.contains(search.getEncrypted(), true) || search.isDecryptionRequested())
				&& StringUtils.isBlank(search.getUserKey()))
			return StringUtils.isBlank(search.getTabId()) ? "redirect:/editSearch"
					: "redirect:/editSearch?tabId="
							+ UriUtils.encodeQueryParam(search.getTabId(), StandardCharsets.UTF_8);
		try {
			session.removeAttribute("searchresults");
			Map<String, String> hierarchy = (Map<String, String>) session.getAttribute("hierarchies");

			HpcCompoundMetadataQueryDTO compoundQuery = constructCriteria(hierarchy,
					hpcSearch != null ? hpcSearch : search);
			if (search.isDetailed())
				compoundQuery.setDetailedResponse(true);

			String authToken = (String) session.getAttribute("hpcUserToken");
			String serviceURL = compoundDataObjectSearchServiceURL;
			if (search.getSearchType() != null && search.getSearchType().equals("collection"))
				serviceURL = compoundCollectionSearchServiceURL;

			WebClient client = HpcClientUtil.getWebClient(serviceURL, sslCertPath, sslCertPassword);
			client.header("Authorization", "Bearer " + authToken);

			HpcSearch exportSearch = hpcSearch != null ? hpcSearch : search;
			int pageNumber = 1;
			int totalPages = 1;
			do {
				compoundQuery.setPage(pageNumber++);
				compoundQuery.setPageSize(10000);
				Response restResponse = client.invoke("POST", compoundQuery);
				if (restResponse.getStatus() == 200) {
					HpcSearchUtil.processResponseResults(hpcSearch != null ? hpcSearch : search, restResponse, model, session);
					totalPages = (int) session.getAttribute("totalPages");
				}
			} while (pageNumber <= totalPages);
			HpcSearchUtil.exportResponseResults(exportSearch.getSearchType(), session, request, response, exportSearch.getDeselectedColumns());
			
		} catch (Exception e) {
			log.error("Unable to export search results: ", e);
			// The request may be a GET, so don't forward to /criteria (its GET starts a new search).
			return "redirect:/criteria/results";
		}
		return null;
	}

	private HpcCompoundMetadataQueryDTO constructCriteria(Map<String, String> hierarchy, HpcSearch search) {
		HpcCompoundMetadataQueryDTO dto = new HpcCompoundMetadataQueryDTO();
		dto.setTotalCount(true);
		HpcCompoundMetadataQuery query = null;
		if (search.getAdvancedCriteria() != null && !search.getAdvancedCriteria().isEmpty())
			query = buildAdvancedSearch(hierarchy, search);
		else
			query = buildSimpleSearch(hierarchy, search);

		if(search.getGlobalMetadataSearchText() != null && !search.getGlobalMetadataSearchText().trim().isEmpty()) {
			if(search.getSearchPathOrMetadata() !=null && search.getSearchPathOrMetadata().equals("path")) {
				HpcMetadataQuery criteria = new HpcMetadataQuery();
				criteria.setAttribute("path");
				criteria.setOperator(HpcMetadataQueryOperator.fromValue("PATH_LIKE"));
				String searchLikeText = "%" + search.getGlobalMetadataSearchText() + "%";
				criteria.setValue(searchLikeText);
				HpcMetadataQueryLevelFilter levelFilter = new HpcMetadataQueryLevelFilter();
				levelFilter.setLevel(1);
				levelFilter.setOperator(HpcMetadataQueryOperator.NUM_GREATER_OR_EQUAL);
				criteria.setLevelFilter(levelFilter);
				query.getQueries().add(criteria);
			} else {
				HpcMetadataQuery criteria = new HpcMetadataQuery();
				criteria.setAttributeMatch(HpcMetadataQueryAttributeMatch.ANY);
				criteria.setOperator(HpcMetadataQueryOperator.fromValue("LIKE"));
				String searchLikeText = "%" + search.getGlobalMetadataSearchText() + "%";
				criteria.setValue(searchLikeText);
				HpcMetadataQueryLevelFilter levelFilter = new HpcMetadataQueryLevelFilter();
				levelFilter.setLevel(1);
				levelFilter.setOperator(HpcMetadataQueryOperator.NUM_GREATER_OR_EQUAL);
				criteria.setLevelFilter(levelFilter);
				query.getQueries().add(criteria);
			}
		}
		logger.info("The Search Query JSON is: " + gson.toJson(query));
		dto.setCompoundQuery(query);
		dto.setDetailedResponse(search.isDetailed());
		if (search.getSearchType().equals("collection"))
			dto.setCompoundQueryType(HpcCompoundMetadataQueryType.COLLECTION);
		else
			dto.setCompoundQueryType(HpcCompoundMetadataQueryType.DATA_OBJECT);
		dto.setDetailedResponse(search.isDetailed());
		dto.setPage(search.getPageNumber());
		dto.setPageSize(search.getPageSize());
		dto.getDeselectedColumns().addAll(search.getDeselectedColumns());
		return dto;
	}

	private HpcCompoundMetadataQuery buildSimpleSearch(Map<String, String> hierarchy, HpcSearch search) {
		HpcCompoundMetadataQuery query = new HpcCompoundMetadataQuery();
		query.setOperator(HpcCompoundMetadataQueryOperator.AND);
		Map<String, HpcMetadataQuery> queriesMap = getQueries(hierarchy, search);
		List<HpcMetadataQuery> queries = new ArrayList<HpcMetadataQuery>();
		Iterator<String> iter = queriesMap.keySet().iterator();
		while (iter.hasNext())
			queries.add(queriesMap.get(iter.next()));

		query.getQueries().addAll(queries);
		return query;
	}

	private Map<String, HpcMetadataQuery> getQueries(Map<String, String> hierarchy, HpcSearch search) {
		Map<String, HpcMetadataQuery> queries = new HashMap<String, HpcMetadataQuery>();
		for (int i = 0; i < search.getAttrName().length; i++) {
			String rowId = search.getRowId()[i];
			String attrName = search.getAttrName()[i];
			String attrValue = search.getAttrValue()[i];
			String operator = search.getOperator()[i];
			boolean selfOnly = search.getSelfAttributeOnly()[i];
			boolean encrypted = (search.getEncrypted() != null && search.getEncrypted().length > 0 ? search.getEncrypted()[i] : false);
			if(encrypted) {
			    try {
			      attrValue = Base64.getEncoder().encodeToString(HpcEncryptionUtil.encrypt(search.getUserKey(), attrValue));
                } catch (Exception e) {
                  // To user, it will indicate no results found.
                  logger.error("Search with encrypted field failed due to ", e);
                  attrValue = "";
                } 
			}
			String level = search.getLevel()[i];
			if (!attrName.isEmpty() && !attrValue.isEmpty() && !operator.isEmpty()) {
				HpcMetadataQuery criteria = new HpcMetadataQuery();
				if (attrName.equals("-1") || attrName.equals("ANY"))
					criteria.setAttributeMatch(HpcMetadataQueryAttributeMatch.ANY);
				else
					criteria.setAttribute(attrName);
				criteria.setValue(attrValue);
				criteria.setOperator(HpcMetadataQueryOperator.fromValue(operator));
				//If its a timestamp operator, specify the format
				if (operator.startsWith("TIMESTAMP_GREATER")) {
					criteria.setValue(attrValue.concat(" 00:00:00").replace("/", "-"));
					criteria.setFormat("MM-DD-YYYY HH24:MI:SS");
				}
				if (operator.startsWith("TIMESTAMP_LESS")) {
					criteria.setValue(attrValue.concat(" 23:59:59").replace("/", "-"));
					criteria.setFormat("MM-DD-YYYY HH24:MI:SS");
				}
				if (level != null) {
					HpcMetadataQueryLevelFilter levelFilter = new HpcMetadataQueryLevelFilter();
					if (selfOnly) {
					    levelFilter.setLevel(1);
					    levelFilter.setOperator(HpcMetadataQueryOperator.EQUAL);
					}
					else if (level.equals("ANY")) {
						levelFilter.setLevel(1);
						levelFilter.setOperator(HpcMetadataQueryOperator.NUM_GREATER_OR_EQUAL);
					} else {
						if (level.equals("Data file") || level.equals("DataObject"))
							levelFilter.setLabel(level);
						else
							levelFilter.setLabel(level);
						levelFilter.setOperator(HpcMetadataQueryOperator.EQUAL);
					}
					criteria.setLevelFilter(levelFilter);
				}
				queries.put(rowId, criteria);
			}
		}
		return queries;
	}

	private HpcCompoundMetadataQuery buildAdvancedSearch(Map<String, String> hierarchy, HpcSearch search) {
		Map<String, HpcMetadataQuery> queries = getQueries(hierarchy, search);
		HpcCompoundQuery compoundQuery = new HpcCompoundQuery();
		compoundQuery.setQueries(queries);
		compoundQuery.setCriteria(search.getAdvancedCriteria());
		return new HpcCompoundSearchBuilder(compoundQuery).build();
	}

	private String getAttributeValue(String attrName, HpcMetadataEntries entries) {
		if (entries == null)
			return null;

		List<HpcMetadataEntry> selfEntries = entries.getSelfMetadataEntries();
		for (HpcMetadataEntry entry : selfEntries) {
			if (StringUtils.equals(entry.getAttribute(), attrName))
				return entry.getValue();
		}
		List<HpcMetadataEntry> parentEntries = entries.getParentMetadataEntries();
		for (HpcMetadataEntry entry : parentEntries) {
			if (StringUtils.equals(entry.getAttribute(), attrName))
				return entry.getValue();
		}
		return null;
	}

	private void populateOperators(Model model) {
		Map<String, String> entries = new HashMap<String, String>();
		entries.put("EQUAL", "=");
		entries.put("NOT_EQUAL", "!=");
		entries.put("NUM_LESS_THAN", "<");
		entries.put("NUM_LESS_OR_EQUAL", "<=");
		entries.put("NUM_GREATER_THAN", ">");
		entries.put("NUM_GREATER_OR_EQUAL", ">=");
		entries.put("LIKE", "LIKE");
		entries.put("TIMESTAMP_LESS_OR_EQUAL", "Date less than or equal to");
		entries.put("TIMESTAMP_GREATER_OR_EQUAL", "Date greater than or equal to");
		entries.put("PATH_LIKE", "Path like");
		Map<String, String> sortedEntries = new TreeMap<String, String>(entries);
		model.addAttribute("operators", sortedEntries);
	}

	private void populateLevelOperators(Model model) {
		Map<String, String> entries = new HashMap<String, String>();
		entries.put("EQUAL", "=");
		entries.put("NOT_EQUAL", "!=");
		entries.put("NUM_LESS_THAN", "<");
		entries.put("NUM_LESS_OR_EQUAL", "<=");
		entries.put("NUM_GREATER_THAN", ">");
		entries.put("NUM_GREATER_OR_EQUAL", ">=");
		entries.put("LIKE", "LIKE");
		entries.put("TIMESTAMP_LESS_OR_EQUAL", "Date less than or equal to");
		entries.put("TIMESTAMP_GREATER_OR_EQUAL", "Date greater than or equal to");
		entries.put("PATH_LIKE", "Path like");
		Map<String, String> sortedEntries = new TreeMap<String, String>(entries);
		model.addAttribute("leveloperators", sortedEntries);
	}

	private void populateMetadata(Model model, String authToken, HpcUserDTO user, String type, HttpSession session) {
		model.addAttribute("doc", user.getDoc());
		if (session.getAttribute("hierarchy") != null) {
			model.addAttribute("hierarchy", session.getAttribute("hierarchy"));
			return;
		}

		HpcMetadataHierarchy dataHierarchy = new HpcMetadataHierarchy();
		List<String> collectionLevels = new ArrayList<String>();
		List<String> dataobjectLevels = new ArrayList<String>();

		List<String> attrs = new ArrayList<String>();
		HpcMetadataAttributesListDTO dto = HpcClientUtil.getMetadataAttrNames(authToken, hpcMetadataAttrsURL,
				sslCertPath, sslCertPassword);
		
		if (dto != null && dto.getCollectionMetadataAttributes() != null) {
			for (HpcMetadataLevelAttributes levelAttrs : dto.getCollectionMetadataAttributes()) {
				String label = levelAttrs.getLevelLabel();
				if (label == null)
					continue;
				// label = "Data file";
				collectionLevels.add(label);
				dataHierarchy.getCollectionAttrsSet().addAll(levelAttrs.getMetadataAttributes());
				dataHierarchy.getCollectionAttrsSet().add("path");
				for (String name : levelAttrs.getMetadataAttributes())
					attrs.add(label + ":collection:" + name);
				attrs.add(label + ":collection:" + "path");
			}
		}

		if (dto != null && dto.getDataObjectMetadataAttributes() != null) {
			for (HpcMetadataLevelAttributes levelAttrs : dto.getDataObjectMetadataAttributes()) {
				String label = levelAttrs.getLevelLabel();
				if (label == null)
					continue;

				dataobjectLevels.add(label);
				dataHierarchy.getDataobjectAttrsSet().addAll(levelAttrs.getMetadataAttributes());
				dataHierarchy.getDataobjectAttrsSet().add("path");
				for (String name : levelAttrs.getMetadataAttributes())
					attrs.add(label + ":datafile:" + name);
				attrs.add(label + ":datafile:" + "path");
			}
		}

		dataHierarchy.setCollectionLevels(collectionLevels);
		dataHierarchy.setDataobjectLevels(dataobjectLevels);
		dataHierarchy.setAllAttributes(attrs);
		model.addAttribute("hierarchy", dataHierarchy);
		session.setAttribute("hierarchy", dataHierarchy);
	}

	private void populateHierarchy(HttpSession session, Model model, String authToken, HpcUserDTO user) {
		try {
			if (session.getAttribute("hierarchies") == null)
				session.setAttribute("hierarchies", getHierarchy(authToken, user, session));
			model.addAttribute("doc", user.getDoc());
		} catch (Exception e) {
			log.error("Unable to get data hierarchy: ", e);
		}
	}

	private Map<String, String> getHierarchy(String authToken, HpcUserDTO user, HttpSession session) {
		Map<String, String> hierarchiesMap = new HashMap<String, String>();
		try {
			HpcDataManagementModelDTO modelDTO = (HpcDataManagementModelDTO) session.getAttribute("userDOCModel");
			if (modelDTO == null) {	
				modelDTO = HpcClientUtil.getDOCModel(authToken, modelServiceURL, sslCertPath, sslCertPassword);
				session.setAttribute("userDOCModel", modelDTO);
			}

			List<HpcDocDataManagementRulesDTO> docRules = modelDTO.getDocRules();
			List<String> hierarchies = new ArrayList<String>();

			for (HpcDocDataManagementRulesDTO docDto : docRules) {
				if (docDto.getDoc().equals(user.getDoc())) {
					for (HpcDataManagementRulesDTO rulesDto : docDto.getRules())
						getHierarchies(rulesDto.getDataHierarchy(), hierarchies);
				}
			}
			int count = 1;
			for (String name : hierarchies)
				hierarchiesMap.put(name, ("" + count++));
		} catch (Exception e) {
			log.error("Unable to get data hierarchy: ", e);
		}
		return hierarchiesMap;
	}

	private List<String> getHierarchies(HpcDataHierarchy hierarchy, List<String> hierarchies) {
		try {
			if (hierarchy == null)
				return hierarchies;
			if (hierarchy.getCollectionType() != null)
				hierarchies.add(hierarchy.getCollectionType());
			List<HpcDataHierarchy> subHierarchies = hierarchy.getSubCollectionsHierarchies();
			if (subHierarchies == null || subHierarchies.isEmpty())
				return hierarchies;
			else {
				for (HpcDataHierarchy sub : subHierarchies)
					getHierarchies(sub, hierarchies);
			}
			return hierarchies;
		} catch (Exception e) {
			log.error("Unable to get data hierarchy: ", e);
		}
		return null;
	}
	
	private void checkSecGroup(String userId, HttpSession session, Model model, String authToken) {
	//Find out if user belongs to any SEC_GROUP
      HpcGroupListDTO groups = (HpcGroupListDTO) session.getAttribute("hpcSecGroup");
      if (groups == null) {
          groups = HpcClientUtil.getUserGroup(authToken, userGroupServiceURL, sslCertPath, sslCertPassword);
          session.setAttribute("hpcSecGroup", groups);
      }
      boolean userInSecGroup = false;
      if(groups != null && CollectionUtils.isNotEmpty(groups.getGroups())) {
        for (HpcGroup group : groups.getGroups()) {
          if (group.getGroupName().contains("_SEC_GROUP")) {
            userInSecGroup = true;
            break;
          }
        }
      }
      model.addAttribute("userInSecGroup", userInSecGroup);
	}

}
