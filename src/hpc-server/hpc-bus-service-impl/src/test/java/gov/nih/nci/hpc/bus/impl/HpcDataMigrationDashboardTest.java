package gov.nih.nci.hpc.bus.impl;

import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationResult;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationStatus;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationType;
import gov.nih.nci.hpc.domain.datatransfer.HpcArchive;
import gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.model.HpcDataMigrationTask;
import gov.nih.nci.hpc.domain.model.HpcDataMigrationTaskResult;
import gov.nih.nci.hpc.domain.model.HpcDataMigrationTaskStatus;
import gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration;
import gov.nih.nci.hpc.domain.model.HpcMigrationTaskFiles;
import gov.nih.nci.hpc.domain.model.HpcRequestInvoker;
import gov.nih.nci.hpc.domain.user.HpcNciAccount;
import gov.nih.nci.hpc.domain.user.HpcUserRole;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.service.HpcDataManagementService;
import gov.nih.nci.hpc.service.HpcDataMigrationService;
import gov.nih.nci.hpc.service.HpcSecurityService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.Spy;

import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

class HpcDataMigrationDashboardTest {
    @Mock
    private HpcDataMigrationService dataMigrationService;

    @Mock
    private HpcSecurityService securityService;

    @Mock
    private HpcDataManagementService dataManagementService;

    @Spy
    @InjectMocks
    private HpcDataMigrationBusServiceImpl busService;

    private AutoCloseable closeable;

    @BeforeEach
    void setUp() {
        closeable = MockitoAnnotations.openMocks(this);
    }

    @AfterEach
    void tearDown() throws Exception {
        closeable.close();
    }

    @Test
    void nonAdminCannotWidenScopeWithRequestParameters() throws HpcException {
        HpcRequestInvoker invoker = getInvoker(HpcUserRole.USER, "owner");
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataMigrationService.countDashboardMigrationTasks(true, "owner", null, null, null, null, null))
                .thenReturn(0);
        when(dataMigrationService.countDashboardMigrationTasks(false, "owner", null, null, null, null, null))
                .thenReturn(0);
        when(dataMigrationService.getDashboardMigrationTasks(true, "owner", null, null, null, null, null, 0, 200))
                .thenReturn(Collections.emptyList());

        var summary = busService.getMigrationTaskSummary(1, 200, "all", "someone-else", null, null, "other-config",
                null, null, null);

        assertEquals(0, summary.getTotalCount());
        verify(dataMigrationService).countDashboardMigrationTasks(true, "owner", null, null, null, null, null);
        verify(dataMigrationService).countDashboardMigrationTasks(false, "owner", null, null, null, null, null);
    }

    @Test
    void summaryCountsAndFlagsOpenTasksWithinTheAuthenticatedUserScope() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(getInvoker(HpcUserRole.USER, "owner"));
        when(dataMigrationService.getDashboardMigrationTaskSummaryCounts(eq("owner"), eq("COLLECTION"), isNull(),
                isNull(), isNull(), isNull(), any(Calendar.class)))
                .thenReturn(Map.of("completed", 8, "failed", 5, "long-running", 3));
        when(dataMigrationService.countDashboardMigrationTasks(true, "owner", "COLLECTION", null, null, null, null))
                .thenReturn(4);
        when(dataMigrationService.countDashboardMigrationTasks(false, "owner", "COLLECTION", null, null, null, null))
                .thenReturn(1);

        Calendar now = Calendar.getInstance();
        Calendar olderThan24Hours = getCalendarAt(now.getTimeInMillis() - 24L * 60 * 60 * 1000 - 1000);
        Calendar youngerThan24Hours = getCalendarAt(now.getTimeInMillis() - 24L * 60 * 60 * 1000 + 60_000);
        List<HpcDataMigrationTaskStatus> openTasks = List.of(
                getActiveTask("received", HpcDataMigrationStatus.RECEIVED, olderThan24Hours),
                getActiveTask("auto-tiering", HpcDataMigrationStatus.AUTO_TIERING_RECEIVED, olderThan24Hours),
                getActiveTask("in-progress", HpcDataMigrationStatus.IN_PROGRESS, olderThan24Hours),
                getActiveTask("recent", HpcDataMigrationStatus.RECEIVED, youngerThan24Hours));
        when(dataMigrationService.getDashboardMigrationTasks(eq(true), eq("owner"), eq("COLLECTION"), isNull(),
                isNull(), isNull(), isNull(), eq("all"), any(Calendar.class), eq(0), eq(200)))
                .thenReturn(openTasks);
        HpcDataMigrationTaskResult completedResult = new HpcDataMigrationTaskResult();
        completedResult.setId("completed");
        completedResult.setResult(HpcDataMigrationResult.COMPLETED_IGNORED_ITEMS);
        HpcDataMigrationTaskStatus completedStatus = new HpcDataMigrationTaskStatus();
        completedStatus.setInProgress(false);
        completedStatus.setResult(completedResult);
        when(dataMigrationService.getDashboardMigrationTasks(eq(false), eq("owner"), eq("COLLECTION"), isNull(),
                isNull(), isNull(), isNull(), eq("all"), any(Calendar.class), eq(0), eq(196)))
                .thenReturn(List.of(completedStatus));

        var summary = busService.getMigrationTaskSummary(1, 200, "all", "another-user", "COLLECTION", null,
                "another-config", null, null, "all");

        assertEquals(5, summary.getTotalCount());
        assertEquals(8, summary.getSummaryCounts().getCompletedCount());
        assertEquals(5, summary.getSummaryCounts().getFailedCount());
        assertEquals(3, summary.getSummaryCounts().getLongRunningCount());
        assertTrue(summary.getTasks().get(0).getLongRunning());
        assertTrue(summary.getTasks().get(1).getLongRunning());
        assertTrue(summary.getTasks().get(2).getLongRunning());
        assertEquals("RECEIVED", summary.getTasks().get(0).getStatus());
        assertEquals("AUTO_TIERING_RECEIVED", summary.getTasks().get(1).getStatus());
        assertEquals("IN_PROGRESS", summary.getTasks().get(2).getStatus());
        assertEquals(Boolean.FALSE, summary.getTasks().get(3).getLongRunning());
        assertEquals(Boolean.FALSE, summary.getTasks().get(4).getLongRunning());
        ArgumentCaptor<Calendar> countCutoff = ArgumentCaptor.forClass(Calendar.class);
        ArgumentCaptor<Calendar> pageCutoff = ArgumentCaptor.forClass(Calendar.class);
        verify(dataMigrationService).getDashboardMigrationTaskSummaryCounts(eq("owner"), eq("COLLECTION"),
                isNull(), isNull(), isNull(), isNull(), countCutoff.capture());
        verify(dataMigrationService).getDashboardMigrationTasks(eq(true), eq("owner"), eq("COLLECTION"), isNull(),
                isNull(), isNull(), isNull(), eq("all"), pageCutoff.capture(), eq(0), eq(200));
        assertEquals(countCutoff.getValue().getTimeInMillis(), pageCutoff.getValue().getTimeInMillis());
    }

    @Test
    void selectedCategoryUsesItsScopeCountAndKeepsAllSummaryCounts() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(getInvoker(HpcUserRole.SYSTEM_ADMIN, "admin"));
        when(dataMigrationService.getDashboardMigrationTaskSummaryCounts(isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), any(Calendar.class)))
                .thenReturn(Map.of("completed", 7, "failed", 2, "long-running", 4));
        when(dataMigrationService.getDashboardMigrationTasks(eq(false), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), eq("completed"), any(Calendar.class), eq(0), eq(200)))
                .thenReturn(List.of(
                        getCompletedFile("completed-1", HpcDataMigrationType.COLLECTION,
                                HpcDataMigrationResult.COMPLETED, null),
                        getCompletedFile("completed-2", HpcDataMigrationType.COLLECTION,
                                HpcDataMigrationResult.COMPLETED_IGNORED_ITEMS, null)));
        when(dataMigrationService.getDashboardMigrationTasks(eq(false), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), eq("failed"), any(Calendar.class), eq(0), eq(200)))
                .thenReturn(List.of(getCompletedFile("failed-1", HpcDataMigrationType.COLLECTION,
                        HpcDataMigrationResult.FAILED, null),
                        getCompletedFile("failed-2", HpcDataMigrationType.COLLECTION,
                                HpcDataMigrationResult.FAILED, null)));
        Calendar longRunningCreated = getCalendarAt(
                System.currentTimeMillis() - 24L * 60 * 60 * 1000 - 1000);
        when(dataMigrationService.getDashboardMigrationTasks(eq(true), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), eq("long-running"), any(Calendar.class), eq(0), eq(200)))
                .thenReturn(List.of(
                        getActiveTask("waiting", HpcDataMigrationStatus.RECEIVED, longRunningCreated),
                        getActiveTask("queued", HpcDataMigrationStatus.AUTO_TIERING_RECEIVED, longRunningCreated),
                        getActiveTask("running", HpcDataMigrationStatus.IN_PROGRESS, longRunningCreated)));

        var completed = busService.getMigrationTaskSummary(
                1, 200, "all", null, null, null, null, null, null, "completed");
        var failed = busService.getMigrationTaskSummary(1, 200, "all", null, null, null, null, null, null, "failed");
        var longRunning = busService.getMigrationTaskSummary(
                1, 200, "all", null, null, null, null, null, null, "long-running");

        assertEquals(7, completed.getTotalCount());
        assertEquals(7, completed.getSummaryCounts().getCompletedCount());
        assertEquals(2, completed.getTasks().size());
        assertEquals(2, failed.getTotalCount());
        assertEquals(7, failed.getSummaryCounts().getCompletedCount());
        assertEquals(2, failed.getSummaryCounts().getFailedCount());
        assertEquals(4, failed.getSummaryCounts().getLongRunningCount());
        assertEquals(4, longRunning.getTotalCount());
        assertEquals(7, longRunning.getSummaryCounts().getCompletedCount());
        assertEquals(2, longRunning.getSummaryCounts().getFailedCount());
        assertEquals(4, longRunning.getSummaryCounts().getLongRunningCount());
        verify(dataMigrationService, never()).countDashboardMigrationTasks(anyBoolean(), any(), any(), any(),
                any(), any(), any());
    }

    @Test
    void unsupportedSummaryFilterIsRejectedAsInvalidRequest() {
        HpcException exception = assertThrows(HpcException.class,
                () -> busService.getMigrationTaskSummary(1, 200, "mine", null, null, null, null, null, null,
                        "unsupported"));

        assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, exception.getErrorType());
        verifyNoMoreInteractions(dataMigrationService, securityService);
    }

    @Test
    void systemAdminMineScopeUsesAuthenticatedOwner() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(getInvoker(HpcUserRole.SYSTEM_ADMIN, "admin"));
        when(dataMigrationService.countDashboardMigrationTasks(true, "admin", null, null, null, null, null))
                .thenReturn(0);
        when(dataMigrationService.countDashboardMigrationTasks(false, "admin", null, null, null, null, null))
                .thenReturn(0);

        var summary = busService.getMigrationTaskSummary(1, 200, "mine", "another-user", null, null, null, null, null, null);

        assertEquals(0, summary.getTotalCount());
        verify(dataMigrationService).countDashboardMigrationTasks(true, "admin", null, null, null, null, null);
        verify(dataMigrationService).countDashboardMigrationTasks(false, "admin", null, null, null, null, null);
    }

    @Test
    void ownerRowsExposeOriginalTypeAndMoveRenameFlagAndHideRetryLineageIds() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(getInvoker(HpcUserRole.USER, "owner"));
        when(dataMigrationService.countDashboardMigrationTasks(true, "owner", null, null, null, null, null))
                .thenReturn(1);
        when(dataMigrationService.countDashboardMigrationTasks(false, "owner", null, null, null, null, null))
                .thenReturn(0);
        HpcDataMigrationTask task = new HpcDataMigrationTask();
        task.setId("task-1");
        task.setType(HpcDataMigrationType.COLLECTION);
        task.setAlignArchivePath(true);
        task.setRetryTaskId("task-2");
        task.setRetryUserId("another-owner");
        task.setFromS3ArchiveConfigurationId("from-config");
        task.setToS3ArchiveConfigurationId("missing-config");
        HpcDataTransferConfiguration from = new HpcDataTransferConfiguration();
        from.setStorageClass("GLACIER_IR");
        from.setExternalStorage(true);
        from.setPosixPath("/mnt/archive");
        HpcFileLocation fromLocation = new HpcFileLocation();
        fromLocation.setFileContainerId("dme-cloudian");
        fromLocation.setFileId("dme-archive");
        HpcArchive fromArchive = new HpcArchive();
        fromArchive.setFileLocation(fromLocation);
        from.setBaseArchiveDestination(fromArchive);
        when(dataManagementService.getS3ArchiveConfiguration("from-config")).thenReturn(from);
        when(dataManagementService.getS3ArchiveConfiguration("missing-config"))
                .thenThrow(new HpcException("missing", HpcErrorType.INVALID_REQUEST_INPUT));
        HpcDataMigrationTaskStatus taskStatus = new HpcDataMigrationTaskStatus();
        taskStatus.setInProgress(true);
        taskStatus.setTask(task);
        when(dataMigrationService.getDashboardMigrationTasks(true, "owner", null, null, null, null, null, 0, 200))
                .thenReturn(List.of(taskStatus));

        var summary = busService.getMigrationTaskSummary(1, 200, "mine", null, null, null, null, null, null, null);

        var row = summary.getTasks().get(0);
        assertEquals("COLLECTION", row.getType());
        assertTrue(row.getAlignArchivePath());
        assertNull(row.getRetryTaskId());
        assertNull(row.getRetryUserId());
        assertEquals("from-config", row.getSourceConfigurationId());
        assertEquals("dme-cloudian", row.getSourceBucket());
        assertEquals("GLACIER_IR", row.getSourceStorageClass());
        assertEquals("dme-archive", row.getSourceObjectId());
        assertEquals("/mnt/archive", row.getSourcePosixPath());
        assertEquals("missing-config", row.getTargetConfigurationId());
        assertNull(row.getTargetBucket());
        assertNull(row.getTargetObjectId());
        assertNull(row.getTargetStorageClass());
        assertNull(row.getTargetPosixPath());
    }

    @Test
    void detailScopesFilePagesAndKeepsTheWholeTaskTotal() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(getInvoker(HpcUserRole.GROUP_ADMIN, "owner"));
        HpcDataMigrationTask parent = new HpcDataMigrationTask();
        parent.setId("bulk");
        parent.setStatus(HpcDataMigrationStatus.IN_PROGRESS);
        parent.setType(HpcDataMigrationType.COLLECTION);
        Calendar created = getCalendarAt(1_767_326_400_000L);
        parent.setCreated(created);
        HpcDataMigrationTaskStatus active = new HpcDataMigrationTaskStatus();
        active.setInProgress(true);
        active.setTask(parent);
        when(dataMigrationService.getDashboardMigrationTask("bulk", "owner")).thenReturn(active);
        HpcMigrationTaskFiles files = new HpcMigrationTaskFiles();
        files.setTotalCount(3);
        files.setSuccessfulItemCount(2);
        files.setTotalMigratedBytes(200L);
        files.getFiles().add(getCompletedFile("file-3", HpcDataMigrationType.DATA_OBJECT, HpcDataMigrationResult.FAILED, 40L));
        when(dataMigrationService.getDashboardMigrationTaskFiles("bulk", "owner", 2, 2)).thenReturn(files);

        var detail = busService.getMigrationTaskDetail("bulk", 2, 2, "all");

        assertEquals("IN_PROGRESS", detail.getTask().getStatus());
        assertEquals(created, detail.getTask().getCreated());
        assertNull(detail.getTask().getCompleted());
        assertEquals(3, detail.getTotalCount());
        assertEquals(2, detail.getSuccessfulItemCount());
        assertEquals(200L, detail.getTotalMigratedBytes());
        assertEquals("FAILED", detail.getFiles().getFirst().getResult());
        assertEquals("Migration failed", detail.getFiles().getFirst().getErrorMessage());
    }

    @Test
    void detailPrefersRecordedLocationsAndMetadataBucketsToConfigurationDefaults() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(getInvoker(HpcUserRole.SYSTEM_ADMIN, "admin"));
        HpcDataTransferConfiguration config = new HpcDataTransferConfiguration();
        HpcArchive archive = new HpcArchive();
        archive.setFileLocation(getLocation("default-bucket", "default-key"));
        config.setBaseArchiveDestination(archive);
        when(dataManagementService.getS3ArchiveConfiguration("config")).thenReturn(config);
        when(dataManagementService.getS3ArchiveConfiguration("missing"))
                .thenThrow(new HpcException("missing", HpcErrorType.INVALID_REQUEST_INPUT));

        HpcDataMigrationTaskStatus active = getActiveTask("bulk", HpcDataMigrationStatus.IN_PROGRESS, null);
        active.getTask().setFromS3ArchiveConfigurationId("config");
        active.getTask().setToS3ArchiveConfigurationId("missing");
        active.getTask().setMetadataFromArchiveFileContainerId("metadata-from");
        active.getTask().setMetadataToArchiveFileContainerId("metadata-to");
        active.getTask().setFromS3ArchiveLocation(getLocation("recorded-from", "from-key"));
        when(dataMigrationService.getDashboardMigrationTask("bulk", null)).thenReturn(active);

        HpcDataMigrationTaskStatus file = getCompletedFile("file", HpcDataMigrationType.DATA_OBJECT_METADATA_UPDATE,
                HpcDataMigrationResult.COMPLETED, null);
        file.getResult().setFromS3ArchiveConfigurationId("config");
        file.getResult().setToS3ArchiveConfigurationId("missing");
        file.getResult().setMetadataFromArchiveFileContainerId("metadata-from");
        file.getResult().setMetadataToArchiveFileContainerId("metadata-to");
        file.getResult().setFromS3ArchiveLocation(getLocation("actual-from", "actual-from-key"));
        file.getResult().setToS3ArchiveLocation(getLocation("actual-to", "actual-to-key"));
        HpcMigrationTaskFiles files = new HpcMigrationTaskFiles();
        files.getFiles().add(file);
        when(dataMigrationService.getDashboardMigrationTaskFiles("bulk", null, 0, 200)).thenReturn(files);

        var detail = busService.getMigrationTaskDetail("bulk", 1, 200, "all");
        assertEquals("recorded-from", detail.getTask().getSourceBucket());
        assertEquals("from-key", detail.getTask().getSourceObjectId());
        assertEquals("metadata-to", detail.getTask().getTargetBucket());
        assertNull(detail.getTask().getTargetObjectId());
        var row = detail.getFiles().getFirst();
        assertEquals("actual-from", row.getSourceBucket());
        assertEquals("actual-from-key", row.getSourceObjectId());
        assertEquals("actual-to", row.getTargetBucket());
        assertEquals("actual-to-key", row.getTargetObjectId());

        active.getTask().setFromS3ArchiveLocation(null);
        assertEquals("metadata-from", busService.getMigrationTaskDetail("bulk", 1, 200, "all")
                .getTask().getSourceBucket());
    }

    @Test
    void detailDoesNotQueryChildrenOfAnInvisibleTask() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(getInvoker(HpcUserRole.SYSTEM_ADMIN, "owner"));

        assertNull(busService.getMigrationTaskDetail("someone-elses-task", 1, 200, "mine"));

        verify(dataMigrationService).getDashboardMigrationTask("someone-elses-task", "owner");
        verifyNoMoreInteractions(dataMigrationService);
    }

    @Test
    void detailCountsOnlySuccessfulPhysicalMigrationsAndPreservesUnknownSize() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(getInvoker(HpcUserRole.SYSTEM_ADMIN, "admin"));
        var move = getCompletedFile("move", HpcDataMigrationType.DATA_OBJECT, HpcDataMigrationResult.COMPLETED, 42L);
        Calendar created = getCalendarAt(1_767_326_400_000L);
        Calendar completed = getCalendarAt(created.getTimeInMillis() + 60_000L);
        move.getResult().setCreated(created);
        move.getResult().setCompleted(completed);
        move.getResult().setAlignArchivePath(true);
        move.getResult().setPath("/collection/renamed.txt");
        when(dataMigrationService.getDashboardMigrationTask("move", null)).thenReturn(move);
        when(dataMigrationService.getDashboardMigrationTask("unknown", null))
                .thenReturn(getCompletedFile("unknown", HpcDataMigrationType.DATA_OBJECT, HpcDataMigrationResult.COMPLETED, null));
        when(dataMigrationService.getDashboardMigrationTask("metadata", null))
                .thenReturn(getCompletedFile("metadata", HpcDataMigrationType.DATA_OBJECT_METADATA_UPDATE,
                        HpcDataMigrationResult.COMPLETED, 42L));

        var migrated = busService.getMigrationTaskDetail("move", 1, 200, null);
        assertEquals(42L, migrated.getTotalMigratedBytes());
        assertEquals("DATA_OBJECT", migrated.getTask().getType());
        assertTrue(migrated.getTask().getAlignArchivePath());
        assertEquals(created, migrated.getTask().getCreated());
        assertEquals(completed, migrated.getTask().getCompleted());
        assertEquals(1, migrated.getTotalCount());
        assertEquals(1, migrated.getSuccessfulItemCount());
        assertEquals(1, migrated.getFiles().size());
        assertEquals("/collection/renamed.txt", migrated.getFiles().getFirst().getPath());
        assertEquals("COMPLETED", migrated.getFiles().getFirst().getResult());
        assertNull(busService.getMigrationTaskDetail("unknown", 1, 200, null).getTotalMigratedBytes());
        assertEquals(0L, busService.getMigrationTaskDetail("metadata", 1, 200, null).getTotalMigratedBytes());
        assertEquals(1, busService.getMigrationTaskDetail("metadata", 1, 200, null).getSuccessfulItemCount());
    }

    private HpcDataMigrationTaskStatus getCompletedFile(String id, HpcDataMigrationType type,
            HpcDataMigrationResult result, Long size) {
        HpcDataMigrationTaskResult file = new HpcDataMigrationTaskResult();
        file.setId(id);
        file.setType(type);
        file.setResult(result);
        file.setSize(size);
        file.setMessage("Internal diagnostic");
        HpcDataMigrationTaskStatus status = new HpcDataMigrationTaskStatus();
        status.setInProgress(false);
        status.setResult(file);
        return status;
    }

    private HpcFileLocation getLocation(String bucket, String fileId) {
        HpcFileLocation location = new HpcFileLocation();
        location.setFileContainerId(bucket);
        location.setFileId(fileId);
        return location;
    }

    private HpcDataMigrationTaskStatus getActiveTask(String id, HpcDataMigrationStatus migrationStatus,
            Calendar created) {
        HpcDataMigrationTask task = new HpcDataMigrationTask();
        task.setId(id);
        task.setStatus(migrationStatus);
        task.setType(HpcDataMigrationType.COLLECTION);
        task.setCreated(created);
        HpcDataMigrationTaskStatus status = new HpcDataMigrationTaskStatus();
        status.setInProgress(true);
        status.setTask(task);
        return status;
    }

    private Calendar getCalendarAt(long epochMillis) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(epochMillis);
        return calendar;
    }

    private HpcRequestInvoker getInvoker(HpcUserRole role, String userId) {
        HpcNciAccount account = new HpcNciAccount();
        account.setUserId(userId);
        HpcRequestInvoker invoker = new HpcRequestInvoker();
        invoker.setNciAccount(account);
        invoker.setUserRole(role);
        return invoker;
    }
}
