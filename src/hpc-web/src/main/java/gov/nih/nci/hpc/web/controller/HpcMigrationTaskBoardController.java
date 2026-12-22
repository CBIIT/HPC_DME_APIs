package gov.nih.nci.hpc.web.controller;

import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationResult;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationStatus;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationType;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskSummaryDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskSummaryRowDTO;
import gov.nih.nci.hpc.dto.security.HpcUserDTO;
import gov.nih.nci.hpc.web.HpcWebException;
import gov.nih.nci.hpc.web.util.HpcClientUtil;
import gov.nih.nci.hpc.web.util.HpcIdentityUtil;
import gov.nih.nci.hpc.web.util.HpcMigrationTaskExcelExporter;
import gov.nih.nci.hpc.web.util.MiscUtil;
import jakarta.ws.rs.ProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

@Controller
public class HpcMigrationTaskBoardController extends AbstractHpcController {
    private static final Logger LOGGER = LoggerFactory.getLogger(HpcMigrationTaskBoardController.class);
    private static final String BOARD_FILTER_QUERY = "migrationBoardFilterQuery";
    private static final String RETRY_CSRF_TOKEN = "migrationRetryCsrfToken";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @Value("${gov.nih.nci.hpc.server.migration.tasks}")
    private String migrationTasksURL;

    @Value("${gov.nih.nci.hpc.server}")
    private String serverURL;

    @Value("${gov.nih.nci.hpc.web.migration.export.maxRows:1048575}")
    private int migrationExportMaxRows = HpcMigrationTaskExcelExporter.DEFAULT_MAX_ROWS;

    @GetMapping("/migrationtasks")
    public String home(@RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "200") int pageSize, @RequestParam(required = false) String scope,
            @RequestParam(required = false) String userId, @RequestParam(required = false) String type,
            @RequestParam(required = false) String statusOrResult,
            @RequestParam(required = false) String configurationId,
            @RequestParam(required = false) String createdFrom, @RequestParam(required = false) String createdTo,
            @RequestParam(required = false) String summaryFilter,
            HttpSession session, Model model) {
        String authToken = (String) session.getAttribute("hpcUserToken");
        HpcUserDTO user = (HpcUserDTO) session.getAttribute("hpcUser");
        if (authToken == null || user == null) {
            return "redirect:/";
        }
        boolean admin = HpcIdentityUtil.isUserSystemAdmin(session);
        summaryFilter = normalizeSummaryFilter(summaryFilter);
        if (summaryFilter == null) {
            summaryFilter = "all";
        }
        if (page < 1) {
            page = 1;
        }
        pageSize = normalizePageSize(pageSize);
        String effectiveScope = effectiveScope(admin, scope);
        Map<String, String> filters = new LinkedHashMap<>();
        if (admin && "all".equals(effectiveScope)) {
            putFilter(filters, "userId", userId);
        }
        if (typeOptions().containsKey(type)) {
            filters.put("type", type);
        }
        if (statusOptions().contains(statusOrResult)) {
            filters.put("statusOrResult", statusOrResult);
        }
        if (admin) {
            putFilter(filters, "configurationId", configurationId);
        }
        LocalDate fromDate = parseDate(createdFrom);
        LocalDate toDate = parseDate(createdTo);
        if (fromDate != null) {
            filters.put("createdFrom", fromDate.toString());
        }
        if (toDate != null) {
            filters.put("createdTo", toDate.toString());
        }
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            model.addAttribute("errorMessage", "Created From must be on or before Created To.");
        }
        HpcMigrationTaskSummaryDTO summary = null;
        try {
            if (!migrationTasksURL.isBlank() && !model.containsAttribute("errorMessage")) {
                String serviceURL = buildServiceURL(page, pageSize, effectiveScope, filters, fromDate, toDate,
                        summaryFilter);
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
        model.addAttribute("summaryCounts", summary != null ? summary.getSummaryCounts() : null);
        model.addAttribute("summaryFilter", summaryFilter);
        model.addAttribute("page", page);
        model.addAttribute("pageSize", pageSize);
        model.addAttribute("totalCount", totalCount);
        model.addAttribute("totalPages", totalPages);
        model.addAttribute("admin", admin);
        model.addAttribute("scope", effectiveScope);
        model.addAttribute("filters", filters);
        String filterOnlyQuery = filterQuery(filters, null);
        String filterQuery = filterQuery(filters, summaryFilter);
        model.addAttribute("filterOnlyQuery", filterOnlyQuery);
        model.addAttribute("filterQuery", filterQuery);
        session.setAttribute(BOARD_FILTER_QUERY, filterOnlyQuery);
        model.addAttribute("typeOptions", typeOptions());
        model.addAttribute("statusOptions", statusOptions());
        return "migrationtaskboard";
    }

    @GetMapping("/migrationtask")
    public String detail(@RequestParam String taskId, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "1") int boardPage, @RequestParam(defaultValue = "200") int pageSize,
            @RequestParam(required = false) String scope, @RequestParam(required = false) String summaryFilter,
            HttpSession session, Model model) {
        String authToken = (String) session.getAttribute("hpcUserToken");
        HpcUserDTO user = (HpcUserDTO) session.getAttribute("hpcUser");
        if (authToken == null || user == null) {
            return "redirect:/";
        }

        boolean admin = HpcIdentityUtil.isUserSystemAdmin(session);
        String effectiveScope = effectiveScope(admin, scope);
        summaryFilter = normalizeSummaryFilter(summaryFilter);
        pageSize = normalizePageSize(pageSize);
        model.addAttribute("scope", effectiveScope);
        model.addAttribute("summaryFilter", summaryFilter);
        model.addAttribute("summaryFilterQuery", filterQuery(Map.of(), summaryFilter));
        model.addAttribute("boardPage", Math.max(1, boardPage));
        model.addAttribute("pageSize", pageSize);
        Object boardFilterQuery = session.getAttribute(BOARD_FILTER_QUERY);
        String filterOnlyQuery = boardFilterQuery instanceof String query ? query : "";
        model.addAttribute("boardFilterQuery", filterOnlyQuery + filterQuery(Map.of(), summaryFilter));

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
                boolean retryable = admin && isRetryable(detail.getTask());
                model.addAttribute("retryable", retryable);
                if (retryable) {
                    synchronized (session) {
                        String csrfToken = (String) session.getAttribute(RETRY_CSRF_TOKEN);
                        if (csrfToken == null) {
                            byte[] bytes = new byte[32];
                            SECURE_RANDOM.nextBytes(bytes);
                            csrfToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
                            session.setAttribute(RETRY_CSRF_TOKEN, csrfToken);
                        }
                        model.addAttribute("retryCsrfToken", csrfToken);
                    }
                }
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

    @GetMapping("/migrationtask/export")
    public ModelAndView export(@RequestParam String taskId, @RequestParam(defaultValue = "1") int boardPage,
            @RequestParam(defaultValue = "200") int pageSize, @RequestParam(required = false) String scope,
            @RequestParam(required = false) String summaryFilter, HttpSession session,
            RedirectAttributes redirectAttributes) {
        String authToken = (String) session.getAttribute("hpcUserToken");
        HpcUserDTO user = (HpcUserDTO) session.getAttribute("hpcUser");
        if (authToken == null || user == null) {
            return new ModelAndView("redirect:/");
        }

        boolean admin = HpcIdentityUtil.isUserSystemAdmin(session);
        String effectiveScope = effectiveScope(admin, scope);
        boardPage = Math.max(1, boardPage);
        pageSize = normalizePageSize(pageSize);
        summaryFilter = normalizeSummaryFilter(summaryFilter);
        if (taskId.isBlank() || taskId.length() > 50) {
            redirectAttributes.addFlashAttribute("exportError", "Invalid migration task ID.");
            redirectAttributes.addAttribute("scope", effectiveScope);
            redirectAttributes.addAttribute("page", boardPage);
            redirectAttributes.addAttribute("pageSize", pageSize);
            if (summaryFilter != null) {
                redirectAttributes.addAttribute("summaryFilter", summaryFilter);
            }
            return new ModelAndView("redirect:/migrationtasks");
        }

        Path exportFile = null;
        try {
            exportFile = Files.createTempFile("migration-task-export-", ".xlsx");
            HpcMigrationTaskExcelExporter exporter = new HpcMigrationTaskExcelExporter();
            long startTime = System.nanoTime();
            HpcMigrationTaskExcelExporter.ExportResult exportResult = exporter.writeWorkbook(exportFile,
                    page -> {
                        String pageUrl = UriComponentsBuilder.fromHttpUrl(migrationTasksURL)
                                .pathSegment("{taskId}")
                                .queryParam("page", page)
                                .queryParam("pageSize", 2000)
                                .queryParam("scope", effectiveScope)
                                .encode().buildAndExpand(taskId).toUriString();
                        return HpcClientUtil.getMigrationTaskDetail(authToken, pageUrl, sslCertPath, sslCertPassword);
                    }, user.getUserId(), migrationExportMaxRows);
            LOGGER.info("Exported migration task {} for user {}: {} of {} files, {} ms",
                    taskId, user.getUserId(), exportResult.filesExported(), exportResult.totalFiles(),
                    (System.nanoTime() - startTime) / 1_000_000);

            Path completedFile = exportFile;
            String filename = "migration-task-" + taskId.replaceAll("[^A-Za-z0-9_-]", "_") + ".xlsx";
            return new ModelAndView((model, request, response) -> {
                response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
                response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"");
                response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                try {
                    Files.copy(completedFile, response.getOutputStream());
                    response.flushBuffer();
                } catch (IOException e) {
                    LOGGER.error("Failed to send migration task export {} to user {}", taskId, user.getUserId(), e);
                    throw e;
                } finally {
                    deleteExportFile(completedFile);
                }
            });
        } catch (HpcMigrationTaskExcelExporter.TaskNotFoundException e) {
            deleteExportFile(exportFile);
            return redirectExportError(redirectAttributes, "/migrationtask", "Migration task not found.",
                    taskId, effectiveScope, boardPage, pageSize, summaryFilter);
        } catch (HpcWebException | ProcessingException | IllegalArgumentException | IOException e) {
            deleteExportFile(exportFile);
            LOGGER.error("Failed to export migration task {} for user {}", taskId, user.getUserId(), e);
            return redirectExportError(redirectAttributes, "/migrationtask",
                    "Migration task export is temporarily unavailable.",
                    taskId, effectiveScope, boardPage, pageSize, summaryFilter);
        }
    }

    @PostMapping("/migrationtask/retry")
    public String retry(@RequestParam String taskId, @RequestParam String type,
            @RequestParam(defaultValue = "true") boolean failedItemsOnly,
            @RequestParam(defaultValue = "1") int boardPage, @RequestParam(defaultValue = "200") int pageSize,
            @RequestParam(required = false) String scope, @RequestParam(required = false) String summaryFilter,
            @RequestParam(required = false) String csrfToken,
            HttpSession session, HttpServletResponse servletResponse,
            RedirectAttributes redirectAttributes) {
        String authToken = (String) session.getAttribute("hpcUserToken");
        HpcUserDTO user = (HpcUserDTO) session.getAttribute("hpcUser");
        if (authToken == null || user == null) {
            return "redirect:/";
        }
        String expectedToken = (String) session.getAttribute(RETRY_CSRF_TOKEN);
        if (expectedToken == null || csrfToken == null || !MessageDigest.isEqual(
                expectedToken.getBytes(StandardCharsets.UTF_8), csrfToken.getBytes(StandardCharsets.UTF_8))) {
            servletResponse.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return null;
        }
        boolean admin = HpcIdentityUtil.isUserSystemAdmin(session);
        String effectiveScope = effectiveScope(admin, scope);
        pageSize = normalizePageSize(pageSize);
        boardPage = Math.max(1, boardPage);
        redirectAttributes.addAttribute("scope", effectiveScope);
        redirectAttributes.addAttribute("boardPage", boardPage);
        redirectAttributes.addAttribute("pageSize", pageSize);
        summaryFilter = normalizeSummaryFilter(summaryFilter);
        if (summaryFilter != null) {
            redirectAttributes.addAttribute("summaryFilter", summaryFilter);
        }
        if (taskId.isBlank() || taskId.length() > 50) {
            redirectAttributes.addFlashAttribute("retryError", "Invalid migration task ID.");
            return "redirect:/migrationtasks";
        }
        redirectAttributes.addAttribute("taskId", taskId);
        if (!admin) {
            redirectAttributes.addFlashAttribute("retryError", "Only system administrators can retry migration tasks.");
            return "redirect:/migrationtask";
        }

        String retryPath = switch (type) {
            case "DATA_OBJECT" -> "/dataObject/migrate/{taskId}/retry";
            case "COLLECTION" -> "/collection/migrate/{taskId}/retry";
            case "DATA_OBJECT_LIST", "COLLECTION_LIST" -> "/migrate/{taskId}/retry";
            default -> null;
        };
        if (retryPath == null) {
            redirectAttributes.addFlashAttribute("retryError", "Retry is not supported for this migration task type.");
            return "redirect:/migrationtask";
        }
        try {
            UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(serverURL).path(retryPath);
            // retryDataObjectMigrationTask has no failedItemsOnly flag: a single data object is its only item.
            if (!"DATA_OBJECT".equals(type)) {
                builder.queryParam("failedItemsOnly", failedItemsOnly);
            }
            String serviceURL = builder.encode().buildAndExpand(taskId).toUriString();
            var response = HpcClientUtil.retryMigrationTask(authToken, serviceURL, sslCertPath, sslCertPassword);
            redirectAttributes.addFlashAttribute("retryTaskId", response.getTaskId());
            redirectAttributes.addFlashAttribute("retryFailedItemsOnly", failedItemsOnly);
        } catch (HpcWebException | ProcessingException | IllegalArgumentException e) {
            LOGGER.error("Failed to retry migration task {} for user {}", taskId, user.getUserId(), e);
            redirectAttributes.addFlashAttribute("retryError", "Retry migration request is not successful: "
                    + (e.getMessage() != null ? e.getMessage() : "unexpected error"));
        }
        return "redirect:/migrationtask";
    }

    private static boolean isRetryable(HpcMigrationTaskSummaryRowDTO task) {
        return !task.getActive() && task.getResult() != null
                && !Boolean.TRUE.equals(task.getAlignArchivePath())
                && !HpcDataMigrationResult.COMPLETED.value().equals(task.getResult())
                && List.of("DATA_OBJECT", "COLLECTION", "DATA_OBJECT_LIST", "COLLECTION_LIST").contains(task.getType());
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

    private ModelAndView redirectExportError(RedirectAttributes redirectAttributes, String path, String message,
            String taskId, String scope, int boardPage, int pageSize, String summaryFilter) {
        redirectAttributes.addFlashAttribute("exportError", message);
        redirectAttributes.addAttribute("taskId", taskId);
        redirectAttributes.addAttribute("scope", scope);
        redirectAttributes.addAttribute("boardPage", boardPage);
        redirectAttributes.addAttribute("pageSize", pageSize);
        if (summaryFilter != null) {
            redirectAttributes.addAttribute("summaryFilter", summaryFilter);
        }
        return new ModelAndView("redirect:" + path);
    }

    private static void deleteExportFile(Path exportFile) {
        if (exportFile == null) {
            return;
        }
        try {
            Files.deleteIfExists(exportFile);
        } catch (IOException e) {
            LOGGER.warn("Failed to delete temporary migration task export file {}", exportFile, e);
        }
    }

    private String buildServiceURL(int page, int pageSize, String scope, Map<String, String> filters,
            LocalDate fromDate, LocalDate toDate, String summaryFilter) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(migrationTasksURL)
                .queryParam("page", page)
                .queryParam("pageSize", pageSize)
                .queryParam("scope", scope);
        filters.forEach((name, value) -> {
            if (!name.startsWith("created")) {
                builder.queryParam(name, value);
            }
        });
        if (fromDate != null) {
            builder.queryParam("createdFrom", fromDate.toString());
        }
        // The server treats createdTo as exclusive; the UI date is inclusive.
        if (toDate != null) {
            builder.queryParam("createdTo", toDate.plusDays(1).toString());
        }
        builder.queryParam("summaryFilter", summaryFilter);
        return builder.build().encode().toUriString();
    }

    private static void putFilter(Map<String, String> filters, String name, String value) {
        if (value != null && !value.isBlank() && value.trim().length() <= 100) {
            filters.put(name, value.trim());
        }
    }

    private static LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String filterQuery(Map<String, String> filters, String summaryFilter) {
        UriComponentsBuilder builder = UriComponentsBuilder.newInstance();
        filters.forEach(builder::queryParam);
        if (summaryFilter != null) {
            builder.queryParam("summaryFilter", summaryFilter);
        }
        String query = builder.build().encode().getQuery();
        return query == null ? "" : "&" + query;
    }

    private static String normalizeSummaryFilter(String summaryFilter) {
        return summaryFilter != null
                && List.of("all", "completed", "failed", "long-running").contains(summaryFilter)
                        ? summaryFilter : null;
    }

    private static Map<String, String> typeOptions() {
        Map<String, String> options = new LinkedHashMap<>();
        options.put(HpcDataMigrationType.DATA_OBJECT.value(), "Data Object");
        options.put(HpcDataMigrationType.DATA_OBJECT_LIST.value(), "Data Object List");
        options.put(HpcDataMigrationType.COLLECTION.value(), "Collection");
        options.put(HpcDataMigrationType.COLLECTION_LIST.value(), "Collection List");
        options.put(HpcDataMigrationType.BULK_AUTO_TIERING.value(), "Auto-Tiering");
        options.put(HpcDataMigrationType.BULK_METADATA_UPDATE.value(), "Bulk Metadata Update");
        options.put(HpcDataMigrationType.DATA_OBJECT_METADATA_UPDATE.value(), "Data Object Metadata Update");
        return options;
    }

    private static List<String> statusOptions() {
        List<String> options = new ArrayList<>();
        for (HpcDataMigrationStatus status : HpcDataMigrationStatus.values()) {
            options.add(status.value());
        }
        for (HpcDataMigrationResult result : HpcDataMigrationResult.values()) {
            options.add(result.value());
        }
        return options;
    }
}
