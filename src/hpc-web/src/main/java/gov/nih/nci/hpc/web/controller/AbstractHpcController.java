package gov.nih.nci.hpc.web.controller;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.ui.Model;
import org.springframework.util.CollectionUtils;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.ModelAndView;
import gov.nih.nci.hpc.domain.databrowse.HpcBookmark;
import gov.nih.nci.hpc.domain.datamanagement.HpcPermission;
import gov.nih.nci.hpc.domain.datamanagement.HpcPermissionForCollection;
import gov.nih.nci.hpc.domain.report.HpcReport;
import gov.nih.nci.hpc.domain.report.HpcReportEntry;
import gov.nih.nci.hpc.domain.report.HpcReportEntryAttribute;
import gov.nih.nci.hpc.domain.report.HpcReportType;
import gov.nih.nci.hpc.dto.databrowse.HpcBookmarkListDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcCollectionDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataManagementModelDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataManagementRulesDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcDocDataManagementRulesDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcUserPermsForCollectionsDTO;
import gov.nih.nci.hpc.dto.security.HpcUserDTO;
import gov.nih.nci.hpc.web.HpcAuthorizationException;
import gov.nih.nci.hpc.web.HpcWebException;
import gov.nih.nci.hpc.web.util.HpcClientUtil;
import gov.nih.nci.hpc.web.util.HpcModelBuilder;
import io.micrometer.common.util.StringUtils;

public abstract class AbstractHpcController {
	@Value("${gov.nih.nci.hpc.ssl.cert}")
	protected String sslCertPath;
	@Value("${gov.nih.nci.hpc.ssl.cert.password}")
	protected String sslCertPassword;
	@Value("${gov.nih.nci.hpc.server.model}")
	private String hpcModelURL;
	@Value("${hpc.SYSTEM_ADMIN}")
	protected String SYSTEM_ADMIN;
	@Value("${hpc.GROUP_ADMIN}")
	protected String GROUP_ADMIN;
	@Value("${hpc.USER}")
	protected String USER;
	
	@Value("${app.version:}")
    protected String version;
	@Value("${app.env:}")
    protected String env;
	@Value("${contact.email:}")
    protected String contactEmail;
	@Value("${gov.nih.nci.hpc.server.bookmark}")
	private String bookmarkServiceURL;
	@Value("${dme.globus.public.endpoints:}")
	private String globusPublicEndpoints;
	@Value("${gov.nih.nci.hpc.server.collection.acl.user}")
	private String collectionAclUserURL;
	@Value("${gov.nih.nci.hpc.server.user.group}")
	private String userGroupServiceURL;
	@Value("${dme.max.allowed.download.size:3000000000000}")
	protected Long maxAllowedDownloadSize;
	@Value("${dme.downtime.message}")
	String downtimeMessage;
	
	//Attribute constants
	protected static final String ATTR_USER_LOGIN = "hpcLogin";
	protected static final String ATTR_USER_TOKEN = "hpcUserToken";
	protected static final String ATTR_USER_DOC_MODEL = "userDOCModel";
	protected static final String ATTR_USER_PERMISSION = "userpermission";
	protected static final String ATTR_ERROR = "error";
	protected static final String ATTR_MESSAGE = "message";
	protected static final String ATTR_BOOKMARKS = "bookmarks";
	protected static final String ATTR_MAX_DOWNLOAD_SIZE_EXCEEDED_MSG = "downloadSizeExceededMsg";
	protected static final String ATTR_CAN_DOWNLOAD = "canDownload";

	//Return constants
	protected static final String RET_DASHBOARD = "dashboard";
	

	protected Logger log = LoggerFactory.getLogger(this.getClass());

	/**
     * Handler for authorization exceptions thrown by HpcUserInterceptor
     *
     * @param req the req
     * @param e   the e
     * @return model and view
     */
    @ExceptionHandler({HpcAuthorizationException.class})
    public ModelAndView handleUnauthorizedException(HttpServletRequest req, Exception e) {
        ModelAndView mav = new ModelAndView();

        mav.setViewName("notauthorized");

        return mav;
    }
    
	@ExceptionHandler({ Exception.class, java.net.ConnectException.class })
	public @ResponseBody HpcResponse handleUncaughtException(Exception ex, WebRequest request,
			HttpServletResponse response) {
		log.error("Converting Uncaught exception to RestResponse : ", ex);
		response.setHeader("Content-Type", "application/json");
		response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
		return new HpcResponse("Error occurred", ex.toString());
	}

	@ExceptionHandler(IllegalArgumentException.class)
	public @ResponseBody HpcResponse handleIllegalArgumentException(IllegalArgumentException ex, WebRequest request,
			HttpServletResponse response) {
		log.error("Converting IllegalArgumentException to RestResponse : ", ex);

		response.setHeader("Content-Type", "application/json");
		response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
		return new HpcResponse("Error occurred", ex.toString());
	}

	@ModelAttribute("downtimeMessage")
	public String getDowntimeMessage() {

		if (StringUtils.isNotEmpty(downtimeMessage) && StringUtils.isNotBlank(downtimeMessage)) {
			return downtimeMessage;
		}
		return null;
	}

	protected HpcDataManagementModelDTO getModelDTO(HttpSession session) {
		String authToken = (String) session.getAttribute(ATTR_USER_TOKEN);
		HpcDataManagementModelDTO modelDTO = (HpcDataManagementModelDTO) session.getAttribute(ATTR_USER_DOC_MODEL);
		if (modelDTO == null) {
			modelDTO = HpcClientUtil.getDOCModel(authToken, hpcModelURL, sslCertPath, sslCertPassword);
			session.setAttribute(ATTR_USER_DOC_MODEL, modelDTO);
		}
		return modelDTO;
	}

	protected void populateUserBasePaths(HpcDataManagementModelDTO modelDTO, String authToken, String userId,
			HpcPermission[] hpcPermissions, String sessionAttribute, String sslCertPath, String sslCertPassword, 
			HttpSession session, HpcModelBuilder hpcModelBuilder) {

		Set<String> userBasePaths = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
		Set<String> userExternalArchives = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);

        //Get this user's permissions for the base paths
        HpcUserPermsForCollectionsDTO permissions = (HpcUserPermsForCollectionsDTO) session.getAttribute("userDOCPermissions");
        if(permissions == null) {
            permissions = HpcClientUtil.getPermissionsForBasePaths(modelDTO, authToken,
                    userId, collectionAclUserURL, sslCertPath, sslCertPassword);
            session.setAttribute("userDOCPermissions", permissions);
        }

        //Extract the base paths that this user has READ, WRITE or OWN permissions to
        if (permissions != null && !CollectionUtils.isEmpty(permissions.getPermissionsForCollections())) {
            for (HpcPermissionForCollection collectionPermission : permissions.getPermissionsForCollections()) {
                if (collectionPermission != null && collectionPermission.getPermission() != null
                        && collectionPermission.getPermission() != HpcPermission.NONE) {
                    userBasePaths.add(collectionPermission.getCollectionPath());
                }
            }
        }
        
        // For the base paths that this user has access to, check if there are any external archive paths.
        for(HpcDocDataManagementRulesDTO docRule: modelDTO.getDocRules()) {
          for(HpcDataManagementRulesDTO rule: docRule.getRules()) {
            if(userBasePaths.contains(rule.getBasePath())) {
              if(StringUtils.isNotEmpty(rule.getExternalArchivePath()))
                userExternalArchives.add(rule.getExternalArchivePath());
            }
          }
              
        }
            
        session.setAttribute(sessionAttribute, userBasePaths);
        session.setAttribute("userExternalArchives", userExternalArchives);
        

	}
	
	protected void populateDOCs(Model model, String authToken, HpcUserDTO user, HttpSession session) {
		List<String> userDOCs = new ArrayList<>();
		if (user.getUserRole().equals("SYSTEM_ADMIN")) {
			List<String> docs = HpcClientUtil.getDOCs(authToken, hpcModelURL, sslCertPath, sslCertPassword, session);
			model.addAttribute("docs", docs);
		} else {
			userDOCs.add(user.getDoc());
			model.addAttribute("docs", userDOCs);
		}
	}
	
	
	protected List<HpcBookmark> fetchCurrentUserBookmarks(HttpSession session) {
	    List<HpcBookmark> retBookmarkList;
	    if (session.getAttribute(ATTR_BOOKMARKS) instanceof List) {
	      // if "bookmarks" session attribute of type List is present, assume component type is HpcBookmark
	      retBookmarkList = (List<HpcBookmark>) session.getAttribute("bookmarks");
	    } else if (null == session.getAttribute(ATTR_USER_TOKEN)) {
	      throw new HpcWebException("No user token is session, so unable to resolve which user.");
	    } else {
	      final String authToken = session.getAttribute(ATTR_USER_TOKEN).toString();
	      final HpcBookmarkListDTO dto = HpcClientUtil.getBookmarks(
	          authToken, bookmarkServiceURL, sslCertPath,
	          sslCertPassword);
	      if (null == dto || null == dto.getBookmarks()) {
	        retBookmarkList = Collections.emptyList();
	      } else {
	        retBookmarkList = dto.getBookmarks();
	        retBookmarkList.sort(Comparator.comparing(HpcBookmark::getName));
	      }
	      session.setAttribute("bookmarks", retBookmarkList);
	    }
	    return retBookmarkList;
	  }
	
	protected String isPublicEndpoint(String endpointUUID) {
		List<String> endpointEntry = Arrays.stream(globusPublicEndpoints.split(","))
				.filter(pairString -> pairString.contains(endpointUUID)).collect(Collectors.toList());
		if (!CollectionUtils.isEmpty(endpointEntry)) {
			String[] endpoint = endpointEntry.get(0).split("\\|");
			return "The UUID <b>" + endpoint[0] + "</b> you selected is for public endpoint <b>" + endpoint[1]
					+ "</b>. "
					+ "<br/>Use a guest collection on this endpoint or create one using the instructions described in "
					+ "<a href='https://wiki.nci.nih.gov/x/cAyKFg'>Preparing to Use Globus</a>.";
		}
		return null;
	}
	
	/**
     * Find out whether download should be disabled based on 
     * dataset size
     *
     * @param dataSize  The size of the dataset
     * @return true if specified dataset may be downloaded;
     *         false otherwise
     */
	protected boolean determineIfDataSetCanBeDownloaded(Long dataSize) {
      
          return dataSize < maxAllowedDownloadSize;

    }
	
	/**
     * Get the collection size from the Report attribute if 
     * possible
     *
     * @param hpcCollectionDTO  The collectionDTO object
     * @return size of the collection if provided;
     *         0 otherwise
     */
	protected Long getCollectionSizeFromReport(HpcCollectionDTO hpcCollectionDTO) {
		Long collectionSize = 0L;
		List<HpcReport> reports = hpcCollectionDTO.getReports();
		if(!CollectionUtils.isEmpty(reports)) {
			for(HpcReport report: reports) {
				if(report.getType().equals(HpcReportType.USAGE_SUMMARY_BY_PATH)) {
					for(HpcReportEntry reportEntry: report.getReportEntries()) {
						if(reportEntry.getAttribute().equals(HpcReportEntryAttribute.TOTAL_DATA_SIZE)) {
							collectionSize = Long.parseLong(reportEntry.getValue());
							break;
						}
					}
				}
			}
		}
		return collectionSize;
	}


}