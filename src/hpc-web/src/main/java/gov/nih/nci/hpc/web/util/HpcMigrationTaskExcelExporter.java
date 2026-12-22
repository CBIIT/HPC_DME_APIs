package gov.nih.nci.hpc.web.util;

import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskDetailDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskSummaryRowDTO;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntFunction;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

/**
 * HpcMigrationTaskExcelExporter.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 *
 * @author HPC-DME Team
 */
public class HpcMigrationTaskExcelExporter {
    public static final int DEFAULT_MAX_ROWS = 1_048_575;

    private static final int ROW_WINDOW_SIZE = 100;
    private static final int MAX_CELL_TEXT_LENGTH = 32_767;
    private static final String TRUNCATION_MARKER = "… [truncated]";
    private static final String EXPORTED_AT_PATTERN = "yyyy-MM-dd HH:mm:ss z";
    private static final DateTimeFormatter EXPORTED_AT_FORMATTER = DateTimeFormatter.ofPattern(EXPORTED_AT_PATTERN);
    private static final String[] FILE_HEADERS = {
            "File Path", "From Archive", "To Archive", "Size (bytes)", "Status", "Message"
    };

    /**
     * Writes a migration task workbook to a temporary file.
     *
     * @param outputPath destination path for the completed workbook
     * @param pageLoader loads a task detail page by its one-based page number
     * @param exportedBy user ID to include in the summary
     * @param configuredMaxRows maximum number of file rows to write
     * @return counts describing the completed export
     * @throws IOException if the workbook cannot be written
     * @throws TaskNotFoundException if the first page does not contain the task
     */
    public ExportResult writeWorkbook(Path outputPath,
            IntFunction<Optional<HpcMigrationTaskDetailDTO>> pageLoader,
            String exportedBy, int configuredMaxRows) throws IOException, TaskNotFoundException {
        int maxRows = normalizeMaxRows(configuredMaxRows);
        HpcMigrationTaskDetailDTO firstPage = pageLoader.apply(1).orElseThrow(TaskNotFoundException::new);
        HpcMigrationTaskSummaryRowDTO task = firstPage.getTask();
        int totalFiles = firstPage.getTotalCount();
        Long totalMigratedBytes = firstPage.getTotalMigratedBytes();
        int filesExported = 0;
        int pageNumber = 1;
        HpcMigrationTaskDetailDTO currentPage = firstPage;
        Set<String> writtenTaskIds = new HashSet<>();

        SXSSFWorkbook workbook = new SXSSFWorkbook(ROW_WINDOW_SIZE);
        try (workbook) {
            try {
            workbook.setCompressTempFiles(true);
            SXSSFSheet summarySheet = workbook.createSheet("Summary");
            SXSSFSheet filesSheet = workbook.createSheet("Files");
            createFileHeader(filesSheet);

            while (true) {
                List<HpcMigrationTaskSummaryRowDTO> files = currentPage.getFiles();
                boolean activeTask = Boolean.TRUE.equals(task.getActive());
                for (HpcMigrationTaskSummaryRowDTO file : files) {
                    if (filesExported >= maxRows) {
                        break;
                    }
                    String fileTaskId = file.getTaskId();
                    if (activeTask && fileTaskId != null && !writtenTaskIds.add(fileTaskId)) {
                        continue;
                    }
                    writeFileRow(filesSheet.createRow(filesExported + 1), file);
                    filesExported++;
                }

                if (filesExported >= maxRows || files.size() < Math.max(1, currentPage.getPageSize())) {
                    break;
                }
                Optional<HpcMigrationTaskDetailDTO> nextPage = pageLoader.apply(++pageNumber);
                if (nextPage.isEmpty()) {
                        throw new IOException("Migration task disappeared while loading export page " + pageNumber);
                }
                currentPage = nextPage.get();
            }

            boolean truncated = filesExported >= maxRows && totalFiles > filesExported;
            filesSheet.setAutoFilter(new CellRangeAddress(0, filesExported, 0, FILE_HEADERS.length - 1));
            writeSummary(summarySheet, task, totalFiles, filesExported, totalMigratedBytes, exportedBy, truncated,
                    ZonedDateTime.now());
            filesSheet.flushRows();
            summarySheet.flushRows();
            try (OutputStream output = Files.newOutputStream(outputPath)) {
                workbook.write(output);
            }
            return new ExportResult(filesExported, totalFiles, truncated);
            } catch (IOException | RuntimeException e) {
                workbook.dispose();
                throw e;
            }
        }
    }

    /**
     * Applies the configured export limit, falling back to Excel's maximum data-row count.
     *
     * @param configuredMaxRows configured maximum file row count
     * @return valid maximum file row count
     */
    public static int normalizeMaxRows(int configuredMaxRows) {
        return configuredMaxRows < 1 || configuredMaxRows > DEFAULT_MAX_ROWS
                ? DEFAULT_MAX_ROWS : configuredMaxRows;
    }

    private static void createFileHeader(Sheet sheet) {
        Row header = sheet.createRow(0);
        for (int column = 0; column < FILE_HEADERS.length; column++) {
            setTextCell(header.createCell(column), FILE_HEADERS[column]);
        }
        sheet.createFreezePane(0, 1);
        sheet.setColumnWidth(0, 14_000);
        sheet.setColumnWidth(1, 8_000);
        sheet.setColumnWidth(2, 8_000);
        sheet.setColumnWidth(3, 4_000);
        sheet.setColumnWidth(4, 4_500);
        sheet.setColumnWidth(5, 10_000);
    }

    private static void writeFileRow(Row row, HpcMigrationTaskSummaryRowDTO file) {
        setTextCell(row.createCell(0), file.getPath());
        setTextCell(row.createCell(1), archiveText(file.getSourceConfigurationId(), file.getSourceBucket(),
                file.getSourceObjectId(), file.getSourceStorageClass(), file.getSourcePosixPath()));
        setTextCell(row.createCell(2), archiveText(file.getTargetConfigurationId(), file.getTargetBucket(),
                file.getTargetObjectId(), file.getTargetStorageClass(), file.getTargetPosixPath()));
        Cell sizeCell = row.createCell(3);
        if (file.getSize() != null) {
            sizeCell.setCellValue(file.getSize().doubleValue());
        }
        setTextCell(row.createCell(4), Boolean.TRUE.equals(file.getActive()) ? file.getStatus() : file.getResult());
        setTextCell(row.createCell(5), file.getErrorMessage());
    }

    private static void writeSummary(Sheet sheet, HpcMigrationTaskSummaryRowDTO task, int totalFiles,
            int filesExported, Long totalMigratedBytes, String exportedBy, boolean truncated, ZonedDateTime exportedAt) {
        int rowIndex = 0;
        rowIndex = writeSummaryText(sheet, rowIndex, "Task ID", task.getTaskId());
        rowIndex = writeSummaryText(sheet, rowIndex, "Type",
                task.getTypeLabel() == null || "Move / Rename".equals(task.getTypeLabel())
                        ? task.getType() : task.getTypeLabel());
        rowIndex = writeSummaryText(sheet, rowIndex, "Move/Rename",
                Boolean.TRUE.equals(task.getAlignArchivePath()) ? "Yes" : "");
        rowIndex = writeSummaryText(sheet, rowIndex, "Status",
                Boolean.TRUE.equals(task.getActive()) ? task.getStatus() : task.getResult());
        if (notBlank(task.getPath())) {
            rowIndex = writeSummaryText(sheet, rowIndex, "Path", task.getPath());
        }
        rowIndex = writeSummaryText(sheet, rowIndex, "From Archive", archiveText(task.getSourceConfigurationId(),
                task.getSourceBucket(), task.getSourceObjectId(), task.getSourceStorageClass(),
                task.getSourcePosixPath()));
        rowIndex = writeSummaryText(sheet, rowIndex, "To Archive", archiveText(task.getTargetConfigurationId(),
                task.getTargetBucket(), task.getTargetObjectId(), task.getTargetStorageClass(),
                task.getTargetPosixPath()));
        if (Boolean.TRUE.equals(task.getActive()) && task.getPercentComplete() != null) {
            rowIndex = writeSummaryText(sheet, rowIndex, "Progress", task.getPercentComplete() + "%");
        }
        String totalSize = totalMigratedBytes == null ? "Unknown"
                : MiscUtil.humanReadableByteCount(totalMigratedBytes, true) + " (" + totalMigratedBytes + " bytes)";
        rowIndex = writeSummaryText(sheet, rowIndex, "Total Size Migrated", totalSize);
        if (notBlank(task.getErrorMessage())) {
            rowIndex = writeSummaryText(sheet, rowIndex, "Error", task.getErrorMessage());
        }
        rowIndex = writeSummaryNumber(sheet, rowIndex, "Total Files", totalFiles);
        rowIndex = writeSummaryNumber(sheet, rowIndex, "Files Exported", filesExported);
        if (truncated) {
            rowIndex = writeSummaryText(sheet, rowIndex, "Note",
                    "File list cut off at " + filesExported + " rows; the task has " + totalFiles + " files.");
        }
        rowIndex = writeSummaryText(sheet, rowIndex, "Exported At", EXPORTED_AT_FORMATTER.format(exportedAt));
        writeSummaryText(sheet, rowIndex, "Exported By", exportedBy);
        sheet.setColumnWidth(0, 6_000);
        sheet.setColumnWidth(1, 14_000);
    }

    private static int writeSummaryText(Sheet sheet, int rowIndex, String label, String value) {
        Row row = sheet.createRow(rowIndex++);
        setTextCell(row.createCell(0), label);
        setTextCell(row.createCell(1), value);
        return rowIndex;
    }

    private static int writeSummaryNumber(Sheet sheet, int rowIndex, String label, int value) {
        Row row = sheet.createRow(rowIndex++);
        setTextCell(row.createCell(0), label);
        row.createCell(1).setCellValue(value);
        return rowIndex;
    }

    private static void setTextCell(Cell cell, String value) {
        String text = value == null ? "" : value;
        if (text.length() > MAX_CELL_TEXT_LENGTH) {
            text = text.substring(0, MAX_CELL_TEXT_LENGTH - TRUNCATION_MARKER.length()) + TRUNCATION_MARKER;
        }
        cell.setCellValue(text);
    }

    private static String archiveText(String configurationId, String bucket, String objectId,
            String storageClass, String posixPath) {
        StringBuilder text = new StringBuilder();
        appendLine(text, notBlank(bucket) ? bucket : configurationId);
        if (notBlank(storageClass)) {
            if (text.length() > 0) {
                text.append(' ');
            }
            text.append('(').append(storageClass).append(')');
        }
        appendLine(text, notBlank(objectId) ? "Prefix: " + objectId : null);
        appendLine(text, notBlank(posixPath) ? "POSIX: " + posixPath : null);
        return text.toString();
    }

    private static void appendLine(StringBuilder text, String value) {
        if (notBlank(value)) {
            if (text.length() > 0) {
                text.append('\n');
            }
            text.append(value);
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    public record ExportResult(int filesExported, int totalFiles, boolean truncated) {
    }

    public static class TaskNotFoundException extends Exception {
        private static final long serialVersionUID = 1L;
    }
}
