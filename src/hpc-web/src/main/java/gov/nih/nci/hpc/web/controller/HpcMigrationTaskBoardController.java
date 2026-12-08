package gov.nih.nci.hpc.web.controller;

import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskSummaryDTO;
import gov.nih.nci.hpc.dto.security.HpcUserDTO;
import gov.nih.nci.hpc.web.HpcWebException;
import gov.nih.nci.hpc.web.util.HpcClientUtil;
import gov.nih.nci.hpc.web.util.HpcIdentityUtil;
import gov.nih.nci.hpc.web.util.MiscUtil;
import jakarta.ws.rs.ProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpSession;

@Controller
public class HpcMigrationTaskBoardController extends AbstractHpcController {
    private static final Logger LOGGER = LoggerFactory.getLogger(HpcMigrationTaskBoardController.class);

    @Value("${gov.nih.nci.hpc.server.migration.tasks}")
    private String migrationTasksURL;

    @GetMapping("/migrationtasks")
    public String home(@RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "200") int pageSize, @RequestParam(required = false) String scope,
            HttpSession session, Model model) {
        String authToken = (String) session.getAttribute("hpcUserToken");
        HpcUserDTO user = (HpcUserDTO) session.getAttribute("hpcUser");
        if (authToken == null || user == null) {
            return "redirect:/";
        }
        boolean admin = HpcIdentityUtil.isUserSystemAdmin(session);
        if (page < 1) {
            page = 1;
        }
        pageSize = normalizePageSize(pageSize);
        String effectiveScope = effectiveScope(admin, scope);
        HpcMigrationTaskSummaryDTO summary = null;
        try {
            if (!migrationTasksURL.isBlank()) {
                String serviceURL = buildServiceURL(page, pageSize, effectiveScope);
                summary = HpcClientUtil.getMigrationTaskSummary(authToken, serviceURL, sslCertPath,
                        sslCertPassword);
            }
        } catch (RuntimeException e) {
            LOGGER.error("Failed to load migration task dashboard for user {}", user.getUserId(), e);
            model.addAttribute("errorMessage", "Migration tasks are temporarily unavailable.");
        }
        if (summary == null && !model.containsAttribute("errorMessage")) {
            model.addAttribute("errorMessage", "Migration tasks are temporarily unavailable.");
        }
        int totalCount = summary != null ? summary.getTotalCount() : 0;
        int totalPages = Math.max(1, (int) Math.ceil((double) totalCount / pageSize));
        model.addAttribute("tasks", summary != null ? summary.getTasks() : java.util.Collections.emptyList());
        model.addAttribute("page", page);
        model.addAttribute("pageSize", pageSize);
        model.addAttribute("totalCount", totalCount);
        model.addAttribute("totalPages", totalPages);
        model.addAttribute("admin", admin);
        model.addAttribute("scope", effectiveScope);
        return "migrationtaskboard";
    }

    @GetMapping("/migrationtask")
    public String detail(@RequestParam String taskId, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "1") int boardPage, @RequestParam(defaultValue = "200") int pageSize,
            @RequestParam(required = false) String scope, HttpSession session, Model model) {
        String authToken = (String) session.getAttribute("hpcUserToken");
        HpcUserDTO user = (HpcUserDTO) session.getAttribute("hpcUser");
        if (authToken == null || user == null) {
            return "redirect:/";
        }

        boolean admin = HpcIdentityUtil.isUserSystemAdmin(session);
        String effectiveScope = effectiveScope(admin, scope);
        pageSize = normalizePageSize(pageSize);
        model.addAttribute("scope", effectiveScope);
        model.addAttribute("boardPage", Math.max(1, boardPage));
        model.addAttribute("pageSize", pageSize);

        if (taskId.isBlank() || taskId.length() > 50) {
            model.addAttribute("errorMessage", "Invalid migration task ID.");
            return "migrationtaskdetail";
        }

        try {
            String serviceURL = UriComponentsBuilder.fromHttpUrl(migrationTasksURL)
                    .pathSegment("{taskId}")
                    .queryParam("page", Math.max(1, page))
                    .queryParam("pageSize", pageSize)
                    .queryParam("scope", effectiveScope)
                    .encode().buildAndExpand(taskId).toUriString();
            var response = HpcClientUtil.getMigrationTaskDetail(authToken, serviceURL, sslCertPath, sslCertPassword);
            if (response.isEmpty()) {
                model.addAttribute("errorMessage", "Migration task not found.");
            } else {
                var detail = response.get();
                model.addAttribute("detail", detail);
                model.addAttribute("task", detail.getTask());
                model.addAttribute("totalPages",
                        Math.max(1, (int) Math.ceil((double) detail.getTotalCount() / detail.getPageSize())));
                Long bytes = detail.getTotalMigratedBytes();
                model.addAttribute("totalMigratedSize",
                        bytes == null ? "Unknown" : bytes < 1000 ? bytes + " B" : MiscUtil.humanReadableByteCount(bytes, true));
            }
        } catch (HpcWebException | ProcessingException | IllegalArgumentException e) {
            LOGGER.error("Failed to load migration task detail for user {}", user.getUserId(), e);
            model.addAttribute("errorMessage", "Migration task details are temporarily unavailable.");
        }
        return "migrationtaskdetail";
    }

    private int normalizePageSize(int pageSize) {
        return switch (pageSize) {
            case 200, 500, 1000, 2000 -> pageSize;
            default -> 200;
        };
    }

    private String effectiveScope(boolean admin, String scope) {
        return admin && !"mine".equals(scope) ? "all" : "mine";
    }

    private String buildServiceURL(int page, int pageSize, String scope) {
        return UriComponentsBuilder.fromHttpUrl(migrationTasksURL)
                .queryParam("page", page)
                .queryParam("pageSize", pageSize)
                .queryParam("scope", scope)
                .build().encode().toUriString();
    }
}
