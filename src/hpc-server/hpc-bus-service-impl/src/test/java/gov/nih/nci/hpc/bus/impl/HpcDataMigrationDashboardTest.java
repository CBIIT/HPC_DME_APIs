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
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.Spy;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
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
        HpcRequestInvoker invoker = invoker(HpcUserRole.USER, "owner");
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataMigrationService.countDashboardMigrationTasks(true, "owner", null, null, null, null, null))
                .thenReturn(0);
        when(dataMigrationService.countDashboardMigrationTasks(false, "owner", null, null, null, null, null))
                .thenReturn(0);
        when(dataMigrationService.getDashboardMigrationTasks(true, "owner", null, null, null, null, null, 0, 200))
                .thenReturn(Collections.emptyList());

        var summary = busService.getMigrationTaskSummary(1, 200, "all", "someone-else", null, null, "other-config",
                null, null);

        assertEquals(0, summary.getTotalCount());
        verify(dataMigrationService).countDashboardMigrationTasks(true, "owner", null, null, null, null, null);
        verify(dataMigrationService).countDashboardMigrationTasks(false, "owner", null, null, null, null, null);
    }

    @Test
    void systemAdminMineScopeUsesAuthenticatedOwner() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(invoker(HpcUserRole.SYSTEM_ADMIN, "admin"));
        when(dataMigrationService.countDashboardMigrationTasks(true, "admin", null, null, null, null, null))
                .thenReturn(0);
        when(dataMigrationService.countDashboardMigrationTasks(false, "admin", null, null, null, null, null))
                .thenReturn(0);

        var summary = busService.getMigrationTaskSummary(1, 200, "mine", "another-user", null, null, null, null, null);

        assertEquals(0, summary.getTotalCount());
        verify(dataMigrationService).countDashboardMigrationTasks(true, "admin", null, null, null, null, null);
        verify(dataMigrationService).countDashboardMigrationTasks(false, "admin", null, null, null, null, null);
    }

    @Test
    void ownerRowsUseMoveRenameLabelAndHideRetryLineageIds() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(invoker(HpcUserRole.USER, "owner"));
        when(dataMigrationService.countDashboardMigrationTasks(true, "owner", null, null, null, null, null))
                .thenReturn(1);
        when(dataMigrationService.countDashboardMigrationTasks(false, "owner", null, null, null, null, null))
                .thenReturn(0);
        HpcDataMigrationTask task = new HpcDataMigrationTask();
        task.setId("task-1");
        task.setType(HpcDataMigrationType.DATA_OBJECT);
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

        var summary = busService.getMigrationTaskSummary(1, 200, "mine", null, null, null, null, null, null);

        var row = summary.getTasks().get(0);
        assertEquals("Move / Rename", row.getTypeLabel());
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
        when(securityService.getRequestInvoker()).thenReturn(invoker(HpcUserRole.GROUP_ADMIN, "owner"));
        HpcDataMigrationTask parent = new HpcDataMigrationTask();
        parent.setId("bulk");
        parent.setStatus(HpcDataMigrationStatus.IN_PROGRESS);
        parent.setType(HpcDataMigrationType.COLLECTION);
        HpcDataMigrationTaskStatus active = new HpcDataMigrationTaskStatus();
        active.setInProgress(true);
        active.setTask(parent);
        when(dataMigrationService.getDashboardMigrationTask("bulk", "owner")).thenReturn(active);
        HpcMigrationTaskFiles files = new HpcMigrationTaskFiles();
        files.setTotalCount(3);
        files.setTotalMigratedBytes(200L);
        files.getFiles().add(completedFile("file-3", HpcDataMigrationType.DATA_OBJECT, HpcDataMigrationResult.FAILED, 40L));
        when(dataMigrationService.getDashboardMigrationTaskFiles("bulk", "owner", 2, 2)).thenReturn(files);

        var detail = busService.getMigrationTaskDetail("bulk", 2, 2, "all");

        assertEquals("IN_PROGRESS", detail.getTask().getStatus());
        assertEquals(3, detail.getTotalCount());
        assertEquals(200L, detail.getTotalMigratedBytes());
        assertEquals("FAILED", detail.getFiles().getFirst().getResult());
        assertEquals("Migration failed", detail.getFiles().getFirst().getErrorMessage());
    }

    @Test
    void detailDoesNotQueryChildrenOfAnInvisibleTask() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(invoker(HpcUserRole.SYSTEM_ADMIN, "owner"));

        assertNull(busService.getMigrationTaskDetail("someone-elses-task", 1, 200, "mine"));

        verify(dataMigrationService).getDashboardMigrationTask("someone-elses-task", "owner");
        verifyNoMoreInteractions(dataMigrationService);
    }

    @Test
    void detailCountsOnlySuccessfulPhysicalMigrationsAndPreservesUnknownSize() throws HpcException {
        when(securityService.getRequestInvoker()).thenReturn(invoker(HpcUserRole.SYSTEM_ADMIN, "admin"));
        var move = completedFile("move", HpcDataMigrationType.DATA_OBJECT, HpcDataMigrationResult.COMPLETED, 42L);
        move.getResult().setAlignArchivePath(true);
        move.getResult().setPath("/collection/renamed.txt");
        when(dataMigrationService.getDashboardMigrationTask("move", null)).thenReturn(move);
        when(dataMigrationService.getDashboardMigrationTask("unknown", null))
                .thenReturn(completedFile("unknown", HpcDataMigrationType.DATA_OBJECT, HpcDataMigrationResult.COMPLETED, null));
        when(dataMigrationService.getDashboardMigrationTask("metadata", null))
                .thenReturn(completedFile("metadata", HpcDataMigrationType.DATA_OBJECT_METADATA_UPDATE,
                        HpcDataMigrationResult.COMPLETED, 42L));

        var migrated = busService.getMigrationTaskDetail("move", 1, 200, null);
        assertEquals(42L, migrated.getTotalMigratedBytes());
        assertEquals("Move / Rename", migrated.getTask().getTypeLabel());
        assertEquals(1, migrated.getTotalCount());
        assertEquals(1, migrated.getFiles().size());
        assertEquals("/collection/renamed.txt", migrated.getFiles().getFirst().getPath());
        assertEquals("COMPLETED", migrated.getFiles().getFirst().getResult());
        assertNull(busService.getMigrationTaskDetail("unknown", 1, 200, null).getTotalMigratedBytes());
        assertEquals(0L, busService.getMigrationTaskDetail("metadata", 1, 200, null).getTotalMigratedBytes());
    }

    private HpcDataMigrationTaskStatus completedFile(String id, HpcDataMigrationType type,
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

    private HpcRequestInvoker invoker(HpcUserRole role, String userId) {
        HpcNciAccount account = new HpcNciAccount();
        account.setUserId(userId);
        HpcRequestInvoker invoker = new HpcRequestInvoker();
        invoker.setNciAccount(account);
        invoker.setUserRole(role);
        return invoker;
    }
}
