package gov.nih.nci.hpc.web.util;

import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskDetailDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskSummaryRowDTO;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HpcMigrationTaskExcelExporterTest {
    @TempDir
    Path tempDir;

    private final HpcMigrationTaskExcelExporter exporter = new HpcMigrationTaskExcelExporter();

    @Test
    void exportsPagedRowsInOrderWithoutActiveTaskDuplicatesAndKeepsTextAsStrings() throws Exception {
        HpcMigrationTaskSummaryRowDTO task = task("task-1", true);
        HpcMigrationTaskSummaryRowDTO first = file("file-1", "=2+2", "IN_PROGRESS", "x".repeat(32_768));
        HpcMigrationTaskSummaryRowDTO second = file("file-2", "/second.txt", "IN_PROGRESS", null);
        HpcMigrationTaskSummaryRowDTO duplicate = file("file-2", "/second.txt", "IN_PROGRESS", null);
        HpcMigrationTaskSummaryRowDTO third = file("file-3", "/third.txt", "FAILED", "transfer failed");
        Map<Integer, HpcMigrationTaskDetailDTO> pages = Map.of(
                1, detail(task, 1, 2, 3, 1200L, first, second),
                2, detail(task, 2, 2, 3, 1200L, duplicate, third),
                3, detail(task, 3, 2, 3, 1200L));
        AtomicInteger lastPage = new AtomicInteger();
        Path output = tempDir.resolve("active.xlsx");

        HpcMigrationTaskExcelExporter.ExportResult result = exporter.writeWorkbook(output,
                page -> {
                    lastPage.set(page);
                    return Optional.ofNullable(pages.get(page));
                }, "owner", HpcMigrationTaskExcelExporter.DEFAULT_MAX_ROWS);

        assertEquals(3, result.filesExported());
        assertEquals(3, lastPage.get());
        try (InputStream input = Files.newInputStream(output); XSSFWorkbook workbook = new XSSFWorkbook(input)) {
            var sheet = workbook.getSheet("Files");
            assertEquals(3, sheet.getLastRowNum());
            assertEquals("/second.txt", sheet.getRow(2).getCell(0).getStringCellValue());
            assertEquals("/third.txt", sheet.getRow(3).getCell(0).getStringCellValue());
            assertEquals(CellType.STRING, sheet.getRow(1).getCell(0).getCellType());
            assertEquals("=2+2", sheet.getRow(1).getCell(0).getStringCellValue());
            assertTrue(sheet.getRow(1).getCell(5).getStringCellValue().endsWith("… [truncated]"));
            assertTrue(sheet.getPaneInformation().isFreezePane());
            assertNotNull(sheet.getCTWorksheet().getAutoFilter());
        }
    }

    @Test
    void writesTaskSummaryAndTruncationDetails() throws Exception {
        HpcMigrationTaskSummaryRowDTO task = task("task-2", false);
        task.setTypeLabel("Data Object");
        task.setResult("COMPLETED");
        task.setPath("/archive/path");
        task.setSourceBucket("source-bucket");
        task.setSourceStorageClass("GLACIER_IR");
        task.setSourceObjectId("/source");
        task.setTargetConfigurationId("target-config");
        task.setErrorMessage("task warning");
        HpcMigrationTaskDetailDTO page = detail(task, 1, 2, 3, 1200L,
                file("file-1", "/one", "COMPLETED", null),
                file("file-2", "/two", "COMPLETED", null));
        AtomicInteger calls = new AtomicInteger();
        Path output = tempDir.resolve("summary.xlsx");

        HpcMigrationTaskExcelExporter.ExportResult result = exporter.writeWorkbook(output,
                pageNumber -> {
                    calls.incrementAndGet();
                    return Optional.of(page);
                }, "support-user", 1);

        assertEquals(1, result.filesExported());
        assertTrue(result.truncated());
        assertEquals(1, calls.get());
        try (InputStream input = Files.newInputStream(output); XSSFWorkbook workbook = new XSSFWorkbook(input)) {
            var summary = workbook.getSheet("Summary");
            assertEquals("task-2", summaryValue(summary, "Task ID"));
            assertEquals("Data Object", summaryValue(summary, "Type"));
            assertEquals("COMPLETED", summaryValue(summary, "Status"));
            assertEquals("/archive/path", summaryValue(summary, "Path"));
            assertEquals("source-bucket (GLACIER_IR)\nPrefix: /source", summaryValue(summary, "From Archive"));
            assertEquals("target-config", summaryValue(summary, "To Archive"));
            assertTrue(summaryValue(summary, "Total Size Migrated").contains("1200 bytes"));
            assertEquals("task warning", summaryValue(summary, "Error"));
            assertEquals("3", summaryValue(summary, "Total Files"));
            assertEquals("1", summaryValue(summary, "Files Exported"));
            assertEquals("File list cut off at 1 rows; the task has 3 files.", summaryValue(summary, "Note"));
            assertFalse(summaryValue(summary, "Exported At").isBlank());
            assertEquals("support-user", summaryValue(summary, "Exported By"));
            assertEquals(1, workbook.getSheet("Files").getLastRowNum());
        }
    }

    @Test
    void usesAnEmptyFilesSheetForTasksWithoutFileRowsAndNormalizesInvalidLimits() throws Exception {
        HpcMigrationTaskDetailDTO page = detail(task("task-empty", false), 1, 2000, 0, null);
        Path output = tempDir.resolve("empty.xlsx");

        exporter.writeWorkbook(output, ignored -> Optional.of(page), "owner", 0);

        try (InputStream input = Files.newInputStream(output); XSSFWorkbook workbook = new XSSFWorkbook(input)) {
            assertEquals(0, workbook.getSheet("Files").getLastRowNum());
            assertEquals("File Path", workbook.getSheet("Files").getRow(0).getCell(0).getStringCellValue());
        }
        assertEquals(HpcMigrationTaskExcelExporter.DEFAULT_MAX_ROWS,
                HpcMigrationTaskExcelExporter.normalizeMaxRows(0));
        assertEquals(HpcMigrationTaskExcelExporter.DEFAULT_MAX_ROWS,
                HpcMigrationTaskExcelExporter.normalizeMaxRows(HpcMigrationTaskExcelExporter.DEFAULT_MAX_ROWS + 1));
    }

    private static String summaryValue(org.apache.poi.ss.usermodel.Sheet sheet, String label) {
        for (var row : sheet) {
            if (label.equals(row.getCell(0).getStringCellValue())) {
                var cell = row.getCell(1);
                return cell.getCellType() == CellType.NUMERIC
                        ? Long.toString((long) cell.getNumericCellValue()) : cell.getStringCellValue();
            }
        }
        throw new AssertionError("Summary row not found: " + label);
    }

    private static HpcMigrationTaskDetailDTO detail(HpcMigrationTaskSummaryRowDTO task, int page, int pageSize,
            int totalCount, Long totalMigratedBytes, HpcMigrationTaskSummaryRowDTO... files) {
        HpcMigrationTaskDetailDTO detail = new HpcMigrationTaskDetailDTO();
        detail.setTask(task);
        detail.setPage(page);
        detail.setPageSize(pageSize);
        detail.setTotalCount(totalCount);
        detail.setTotalMigratedBytes(totalMigratedBytes);
        detail.getFiles().addAll(List.of(files));
        return detail;
    }

    private static HpcMigrationTaskSummaryRowDTO task(String taskId, boolean active) {
        HpcMigrationTaskSummaryRowDTO task = new HpcMigrationTaskSummaryRowDTO();
        task.setTaskId(taskId);
        task.setType("COLLECTION");
        task.setStatus(active ? "IN_PROGRESS" : null);
        task.setActive(active);
        return task;
    }

    private static HpcMigrationTaskSummaryRowDTO file(String taskId, String path, String status, String message) {
        HpcMigrationTaskSummaryRowDTO file = new HpcMigrationTaskSummaryRowDTO();
        file.setTaskId(taskId);
        file.setPath(path);
        file.setActive(true);
        file.setStatus(status);
        file.setErrorMessage(message);
        file.setSize(42L);
        return file;
    }
}
