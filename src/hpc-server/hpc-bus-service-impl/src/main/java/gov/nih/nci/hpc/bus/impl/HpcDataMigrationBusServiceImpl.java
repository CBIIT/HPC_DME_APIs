/**
 * HpcDataManagementBusServiceImpl.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.bus.impl;

import gov.nih.nci.hpc.bus.HpcDataManagementBusService;
import gov.nih.nci.hpc.bus.HpcDataMigrationBusService;
import gov.nih.nci.hpc.bus.HpcDataSearchBusService;
import gov.nih.nci.hpc.bus.aspect.HpcExecuteAsSystemAccount;
import gov.nih.nci.hpc.domain.datamanagement.HpcCollection;
import gov.nih.nci.hpc.domain.datamanagement.HpcCollectionListingEntry;
import gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationResult;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationStatus;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationType;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus;
import gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation;
import gov.nih.nci.hpc.domain.datatransfer.HpcUploadSource;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.error.HpcRequestRejectReason;
import gov.nih.nci.hpc.domain.metadata.*;
import gov.nih.nci.hpc.domain.model.*;
import gov.nih.nci.hpc.domain.user.HpcUserRole;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataObjectListDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcDataObjectRegistrationRequestDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcBulkMigrationRequestDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMetadataMigrationRequestDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationRequestDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationResponseDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskDetailDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskSummaryDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskSummaryCountsDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskSummaryRowDTO;
import gov.nih.nci.hpc.dto.datasearch.HpcCompoundMetadataQueryDTO;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.service.*;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;

/**
 * HPC Data Management Business Service Implementation.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcDataMigrationBusServiceImpl implements HpcDataMigrationBusService {

    // ---------------------------------------------------------------------//
    // Constants
    // ---------------------------------------------------------------------//

    // ---------------------------------------------------------------------//
    // Instance members
    // ---------------------------------------------------------------------//

    // The logger instance.
    private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

    // The collection download task executor.
    @Autowired
    @Qualifier("hpcDataObjectMetadataUpdateTaskExecutor")
    Executor dataObjectMetadataUpdateTaskExecutor = null;

    // The Data Migration Application Service Instance.
    @Autowired
    private HpcDataMigrationService dataMigrationService = null;

    // The Data Management Application Service Instance.
    @Autowired
    private HpcDataManagementService dataManagementService = null;

    // The Data Management Business Service Instance.
    @Autowired
    private HpcDataManagementBusService dataManagementBusService = null;

    // The Metadata Application Service Instance.
    @Autowired
    private HpcMetadataService metadataService = null;

    // The Security Application Service Instance.
    @Autowired
    private HpcSecurityService securityService = null;

    // The Data Transfer Application Service Instance.
    @Autowired
    private HpcDataTransferService dataTransferService = null;

    // The Data Search Business Service Instance.
    @Autowired
    private HpcDataSearchBusService dataSearchBusService = null;

    @Value("${hpc.bus.getMetadataUpdateObjectsDefaultPageSize}")
    private int getMetadataUpdateObjectsDefaultPageSize = 0;

    // ---------------------------------------------------------------------//
    // Constructors
    // ---------------------------------------------------------------------//

    /**
     * Constructor for Spring Dependency Injection.
     */
    private HpcDataMigrationBusServiceImpl() {
    }

    // ---------------------------------------------------------------------//
    // Methods
    // ---------------------------------------------------------------------//

    // ---------------------------------------------------------------------//
    // HpcDataMigrationBusService Interface Implementation
    // ---------------------------------------------------------------------//

    @Override
    public HpcMigrationTaskSummaryDTO getMigrationTaskSummary(int page, int pageSize, String scope, String userId,
            String type, String statusOrResult, String configurationId, Calendar createdFrom, Calendar createdTo,
            String summaryFilter) throws HpcException {
        long started = System.nanoTime();
        int offset = getDashboardPageOffset(page, pageSize);
        if (createdFrom != null && createdTo != null && !createdFrom.before(createdTo)) {
            throw new HpcException("createdFrom must be earlier than createdTo", HpcErrorType.INVALID_REQUEST_INPUT);
        }
        if (type != null && !isMigrationType(type)) {
            throw new HpcException("Unknown migration type: " + type, HpcErrorType.INVALID_REQUEST_INPUT);
        }
        if (statusOrResult != null && !isMigrationState(statusOrResult)) {
            throw new HpcException("Unknown migration status or result: " + statusOrResult,
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }
        if (!isDashboardSummaryFilter(summaryFilter)) {
            throw new HpcException("Unknown migration task summary filter: " + summaryFilter,
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }
        var invoker = getDashboardInvoker(scope);
        boolean admin = HpcUserRole.SYSTEM_ADMIN.equals(invoker.getUserRole());
        String effectiveScope = !admin || "mine".equals(scope) ? "mine" : "all";
        String scopedUserId;
        if ("mine".equals(effectiveScope)) {
            scopedUserId = invoker.getNciAccount().getUserId();
        } else {
            scopedUserId = userId;
        }
        String scopedConfigurationId = admin ? configurationId : null;

        Calendar longRunningBefore = null;
        int activeCount;
        int completedCount;
        if (summaryFilter == null) {
            activeCount = dataMigrationService.countDashboardMigrationTasks(true, scopedUserId, type,
                    statusOrResult, scopedConfigurationId, createdFrom, createdTo);
            completedCount = dataMigrationService.countDashboardMigrationTasks(false, scopedUserId, type,
                    statusOrResult, scopedConfigurationId, createdFrom, createdTo);
        } else {
            longRunningBefore = getDashboardLongRunningCutoff();
            Map<String, Integer> counts = dataMigrationService.getDashboardMigrationTaskSummaryCounts(scopedUserId,
                    type, statusOrResult, scopedConfigurationId, createdFrom, createdTo, longRunningBefore);
            HpcMigrationTaskSummaryCountsDTO summaryCounts = new HpcMigrationTaskSummaryCountsDTO();
            summaryCounts.setCompletedCount(counts.get("completed"));
            summaryCounts.setFailedCount(counts.get("failed"));
            summaryCounts.setLongRunningCount(counts.get("long-running"));

            switch (summaryFilter) {
                case "all" -> {
                    activeCount = dataMigrationService.countDashboardMigrationTasks(true, scopedUserId, type,
                            statusOrResult, scopedConfigurationId, createdFrom, createdTo);
                    completedCount = dataMigrationService.countDashboardMigrationTasks(false, scopedUserId, type,
                            statusOrResult, scopedConfigurationId, createdFrom, createdTo);
                }
                case "completed", "failed" -> {
                    activeCount = 0;
                    completedCount = "completed".equals(summaryFilter)
                            ? summaryCounts.getCompletedCount() : summaryCounts.getFailedCount();
                }
                case "long-running" -> {
                    activeCount = summaryCounts.getLongRunningCount();
                    completedCount = 0;
                }
                default -> throw new IllegalStateException("Validated summary filter became invalid");
            }

            HpcMigrationTaskSummaryDTO summary = buildDashboardTaskPage(page, pageSize, offset, activeCount,
                    completedCount, scopedUserId, type, statusOrResult, scopedConfigurationId, createdFrom,
                    createdTo, summaryFilter, longRunningBefore, admin, summaryCounts, invoker, effectiveScope,
                    started);
            return summary;
        }

        return buildDashboardTaskPage(page, pageSize, offset, activeCount, completedCount, scopedUserId, type,
                statusOrResult, scopedConfigurationId, createdFrom, createdTo, null, null, admin, null, invoker,
                effectiveScope, started);
    }

    
    @Override
    public HpcMigrationTaskDetailDTO getMigrationTaskDetail(String taskId, int page, int pageSize, String scope)
            throws HpcException {
        if (StringUtils.isBlank(taskId) || taskId.length() > 50) {
            throw new HpcException("Invalid migration task ID", HpcErrorType.INVALID_REQUEST_INPUT);
        }
        int offset = getDashboardPageOffset(page, pageSize);
        var invoker = getDashboardInvoker(scope);
        boolean admin = HpcUserRole.SYSTEM_ADMIN.equals(invoker.getUserRole());
        String userId = !admin || "mine".equals(scope) ? invoker.getNciAccount().getUserId() : null;
        var taskStatus = dataMigrationService.getDashboardMigrationTask(taskId, userId);
        if (taskStatus == null) {
            return null;
        }

        HpcMigrationTaskDetailDTO detail = new HpcMigrationTaskDetailDTO();
        HpcMigrationTaskSummaryRowDTO task = toDashboardRow(taskStatus, admin);
        detail.setTask(task);
        detail.setPage(page);
        detail.setPageSize(pageSize);

        if (HpcDataMigrationType.DATA_OBJECT.value().equals(task.getType())
                || HpcDataMigrationType.DATA_OBJECT_METADATA_UPDATE.value().equals(task.getType())) {
            detail.setTotalCount(1);
            detail.setSuccessfulItemCount(
                    HpcDataMigrationResult.COMPLETED.value().equals(task.getResult()) ? 1 : 0);
            detail.setTotalMigratedBytes(0L);
            if (HpcDataMigrationType.DATA_OBJECT.value().equals(task.getType())
                    && HpcDataMigrationResult.COMPLETED.value().equals(task.getResult())) {
                detail.setTotalMigratedBytes(task.getSize());
            }
            if (offset == 0) {
                detail.getFiles().add(task);
            }
        } else {
            var files = dataMigrationService.getDashboardMigrationTaskFiles(taskId, userId, offset, pageSize);
            detail.setTotalCount(files.getTotalCount());
            detail.setSuccessfulItemCount(files.getSuccessfulItemCount());
            detail.setTotalMigratedBytes(files.getTotalMigratedBytes());
            files.getFiles().forEach(file -> detail.getFiles().add(toDashboardRow(file, admin)));
        }
        return detail;
    }
    
    private HpcMigrationTaskSummaryDTO buildDashboardTaskPage(int page, int pageSize, int offset, int activeCount,
        int completedCount, String scopedUserId, String type, String statusOrResult, String scopedConfigurationId,
        Calendar createdFrom, Calendar createdTo, String summaryFilter, Calendar longRunningBefore,
        boolean admin, HpcMigrationTaskSummaryCountsDTO summaryCounts, HpcRequestInvoker invoker,
        String effectiveScope, long started) throws HpcException {

    HpcMigrationTaskSummaryDTO summary = new HpcMigrationTaskSummaryDTO();
    summary.setPage(page);
    summary.setPageSize(pageSize);
    summary.setTotalCount(activeCount + completedCount);
    summary.setSummaryCounts(summaryCounts);

    if (offset < activeCount) {
        List<HpcDataMigrationTaskStatus> activeTasks = getDashboardTaskPage(true, scopedUserId, type,
                statusOrResult, scopedConfigurationId, createdFrom, createdTo, summaryFilter, longRunningBefore,
                offset, pageSize);
        activeTasks.forEach(taskStatus -> summary.getTasks().add(
                toDashboardRow(taskStatus, admin, longRunningBefore, summaryFilter != null)));
        int remaining = pageSize - activeTasks.size();
        if (remaining > 0) {
            List<HpcDataMigrationTaskStatus> completedTasks = getDashboardTaskPage(false, scopedUserId, type,
                    statusOrResult, scopedConfigurationId, createdFrom, createdTo, summaryFilter,
                    longRunningBefore, 0, remaining);
            completedTasks.forEach(taskStatus -> summary.getTasks().add(
                    toDashboardRow(taskStatus, admin, longRunningBefore, summaryFilter != null)));
        }
    } else {
        int completedOffset = offset - activeCount;
        if (completedOffset < completedCount) {
            List<HpcDataMigrationTaskStatus> completedTasks = getDashboardTaskPage(false, scopedUserId, type,
                    statusOrResult, scopedConfigurationId, createdFrom, createdTo, summaryFilter,
                    longRunningBefore, completedOffset, pageSize);
            completedTasks.forEach(taskStatus -> summary.getTasks().add(
                    toDashboardRow(taskStatus, admin, longRunningBefore, summaryFilter != null)));
        }
    }
    logger.info("Migration task summary: caller={}, scope={}, page={}, pageSize={}, type={}, state={}, "
                    + "configurationId={}, totalCount={}, durationMs={}",
            invoker.getNciAccount().getUserId(), effectiveScope, page, pageSize, type,
            statusOrResult, scopedConfigurationId, summary.getTotalCount(),
            (System.nanoTime() - started) / 1_000_000);
    return summary;
}


    @Override
    public HpcMigrationResponseDTO migrateDataObject(String path, HpcMigrationRequestDTO migrationRequest,
                                                     boolean alignArchivePath) throws HpcException {
        return migrateDataObject(path, securityService.getRequestInvoker().getNciAccount().getUserId(), null,
                migrationRequest, alignArchivePath, null, null);
    }

    @Override
    public HpcMigrationResponseDTO migrateCollection(String path, HpcMigrationRequestDTO migrationRequest,
                                                     boolean alignArchivePath) throws HpcException {
        return migrateCollection(path, securityService.getRequestInvoker().getNciAccount().getUserId(),
                migrationRequest, alignArchivePath, null, null, null);
    }

    @Override
    public HpcMigrationResponseDTO migrateDataObjectsOrCollections(HpcBulkMigrationRequestDTO migrationRequest)
            throws HpcException {
        return migrateDataObjectsOrCollections(migrationRequest,
                securityService.getRequestInvoker().getNciAccount().getUserId(), null, null, null);
    }

    @Override
    public HpcMigrationResponseDTO retryDataObjectMigrationTask(String taskId) throws HpcException {
        // Input validation.
        HpcDataMigrationTaskStatus taskStatus = dataMigrationService.getMigrationTaskStatus(taskId,
                HpcDataMigrationType.DATA_OBJECT);
        if (taskStatus == null) {
            throw new HpcException("Data object migration task not found: " + taskId,
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }
        if (taskStatus.getInProgress() || taskStatus.getResult() == null) {
            throw new HpcException("Data object migration task in-progress: " + taskId,
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }
        if (taskStatus.getResult() != null
                && taskStatus.getResult().getResult().equals(HpcDataMigrationResult.COMPLETED)) {
            throw new HpcException("Data-object migration task already completed: " + taskId,
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }
        HpcDataMigrationTaskResult migrationTask = taskStatus.getResult();
        HpcMigrationRequestDTO migrationRequest = new HpcMigrationRequestDTO();
        migrationRequest.setS3ArchiveConfigurationId(migrationTask.getToS3ArchiveConfigurationId());

        return migrateDataObject(migrationTask.getPath(), migrationTask.getUserId(), null, migrationRequest,
                migrationTask.getAlignArchivePath(), taskId,
                securityService.getRequestInvoker().getNciAccount().getUserId());
    }

    @Override
    public HpcMigrationResponseDTO retryCollectionMigrationTask(String taskId, Boolean failedItemsOnly)
            throws HpcException {
        // Input validation.
        HpcDataMigrationTaskStatus taskStatus = dataMigrationService.getMigrationTaskStatus(taskId,
                HpcDataMigrationType.COLLECTION);
        if (taskStatus == null) {
            throw new HpcException("Collection migration task not found: " + taskId,
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }
        if (taskStatus.getInProgress() || taskStatus.getResult() == null) {
            throw new HpcException("Collection migration task in-progress: " + taskId,
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }
        if (taskStatus.getResult() != null
                && taskStatus.getResult().getResult().equals(HpcDataMigrationResult.COMPLETED)) {
            throw new HpcException("Collection migration task already completed: " + taskId,
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }
        HpcDataMigrationTaskResult migrationTask = taskStatus.getResult();
        HpcMigrationRequestDTO migrationRequest = new HpcMigrationRequestDTO();
        migrationRequest.setS3ArchiveConfigurationId(migrationTask.getToS3ArchiveConfigurationId());

        return migrateCollection(migrationTask.getPath(), migrationTask.getUserId(), migrationRequest,
                migrationTask.getAlignArchivePath(), taskId,
                securityService.getRequestInvoker().getNciAccount().getUserId(),
                Optional.ofNullable(failedItemsOnly).orElse(true));
    }

    @Override
    public HpcMigrationResponseDTO retryDataObjectsOrCollectionsMigrationTask(String taskId, Boolean failedItemsOnly)
            throws HpcException {
        // Input validation.
        HpcDataMigrationTaskStatus taskStatus = dataMigrationService.getMigrationTaskStatus(taskId,
                HpcDataMigrationType.DATA_OBJECT_LIST);
        if (taskStatus == null) {
            taskStatus = dataMigrationService.getMigrationTaskStatus(taskId, HpcDataMigrationType.COLLECTION_LIST);
        }
        if (taskStatus == null) {
            throw new HpcException("Bulk migration task not found: " + taskId, HpcErrorType.INVALID_REQUEST_INPUT);
        }
        if (taskStatus.getInProgress() || taskStatus.getResult() == null) {
            throw new HpcException("Bulk migration task in-progress: " + taskId, HpcErrorType.INVALID_REQUEST_INPUT);
        }
        if (taskStatus.getResult() != null
                && taskStatus.getResult().getResult().equals(HpcDataMigrationResult.COMPLETED)) {
            throw new HpcException("Bulk migration task already completed: " + taskId,
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }
        HpcDataMigrationTaskResult migrationTask = taskStatus.getResult();
        HpcBulkMigrationRequestDTO migrationRequest = new HpcBulkMigrationRequestDTO();
        migrationRequest.setS3ArchiveConfigurationId(migrationTask.getToS3ArchiveConfigurationId());
        migrationRequest.getDataObjectPaths().addAll(migrationTask.getDataObjectPaths());
        migrationRequest.getCollectionPaths().addAll(migrationTask.getCollectionPaths());

        return migrateDataObjectsOrCollections(migrationRequest, migrationTask.getUserId(), taskId,
                securityService.getRequestInvoker().getNciAccount().getUserId(),
                Optional.ofNullable(failedItemsOnly).orElse(true));
    }

    @Override
    public HpcMigrationResponseDTO migrateMetadata(HpcMetadataMigrationRequestDTO metadataMigrationRequest)
            throws HpcException {
        // Input Validation
        if (metadataMigrationRequest == null) {
            throw new HpcException("Metadata migration request is null", HpcErrorType.INVALID_REQUEST_INPUT);
        }

        if (StringUtils.isEmpty(metadataMigrationRequest.getFromS3ArchiveConfigurationId())) {
            throw new HpcException("from S3 archive configuration ID is empty", HpcErrorType.INVALID_REQUEST_INPUT);
        } else {
            // Exception will be thrown if the S3 config ID can't be found.
            dataManagementService.getS3ArchiveConfiguration(metadataMigrationRequest.getFromS3ArchiveConfigurationId());
        }

        if (StringUtils.isEmpty(metadataMigrationRequest.getToS3ArchiveConfigurationId())) {
            throw new HpcException("To S3 archive configuration ID is empty", HpcErrorType.INVALID_REQUEST_INPUT);
        } else {
            // Exception will be thrown if the S3 config ID can't be found.
            dataManagementService.getS3ArchiveConfiguration(metadataMigrationRequest.getToS3ArchiveConfigurationId());
        }

        if (metadataMigrationRequest.getFromS3ArchiveConfigurationId()
                .equals(metadataMigrationRequest.getToS3ArchiveConfigurationId())) {
            throw new HpcException("From/To S3 archive configuration ID is identical",
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }

        if (StringUtils.isEmpty(metadataMigrationRequest.getFromArchiveFileContainerId())) {
            throw new HpcException("From Archive File Container ID is empty", HpcErrorType.INVALID_REQUEST_INPUT);
        }

        if (StringUtils.isEmpty(metadataMigrationRequest.getToArchiveFileContainerId())) {
            throw new HpcException("To Archive File Container ID is empty", HpcErrorType.INVALID_REQUEST_INPUT);
        }

        // Create a migration task to perform bulk metadata update.
        // Notes:
        // 1. toArchiveFileContainerId is optional and defaulted to
        // fromArchiveFileContainerId if not provided by the caller.
        // 2. archiveFileIdPattern is optional and defaulted to '%' (match-all) if not
        // provided by the caller
        HpcMigrationResponseDTO migrationResponse = new HpcMigrationResponseDTO();
        migrationResponse
                .setTaskId(dataMigrationService
                        .createMetadataMigrationTask(metadataMigrationRequest.getFromS3ArchiveConfigurationId(),
                                metadataMigrationRequest.getToS3ArchiveConfigurationId(),
                                metadataMigrationRequest.getFromArchiveFileContainerId(),
                                !StringUtils.isEmpty(metadataMigrationRequest.getToArchiveFileContainerId())
                                        ? metadataMigrationRequest.getToArchiveFileContainerId()
                                        : metadataMigrationRequest.getFromArchiveFileContainerId(),
                                !StringUtils.isEmpty(metadataMigrationRequest.getArchiveFileIdPattern())
                                        ? metadataMigrationRequest.getArchiveFileIdPattern()
                                        : "%",
                                securityService.getRequestInvoker().getNciAccount().getUserId())
                        .getId());

        return migrationResponse;
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void processDataObjectMigrationReceived() throws HpcException {
        dataMigrationService.getDataMigrationTasks(HpcDataMigrationStatus.RECEIVED, HpcDataMigrationType.DATA_OBJECT)
                .forEach(dataObjectMigrationTask -> {
                    if (markInProcess(dataObjectMigrationTask)) {
                        try {
                            logger.info("Migrating Data Object: task - {}, path - {}", dataObjectMigrationTask.getId(),
                                    dataObjectMigrationTask.getPath());
                            dataMigrationService.migrateDataObject(dataObjectMigrationTask);

                        } catch (HpcException e) {
                            logger.error("Failed to migrate data object: task - {}, path - {}",
                                    dataObjectMigrationTask.getId(), dataObjectMigrationTask.getPath(), e);
                            try {
                                dataMigrationService.completeDataObjectMigrationTask(dataObjectMigrationTask,
                                        HpcDataMigrationResult.FAILED, e.getMessage(), null, null);

                            } catch (HpcException ex) {
                                logger.error("Failed to complete data object migration: task - {}, path - {}",
                                        dataObjectMigrationTask.getId(), dataObjectMigrationTask.getPath(), ex);
                            }
                        } finally {
                            doneProcessingDataMigrationTask(dataObjectMigrationTask);
                        }
                    }
                });
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void processCollectionMigrationReceived() throws HpcException {
        dataMigrationService.getDataMigrationTasks(HpcDataMigrationStatus.RECEIVED, HpcDataMigrationType.COLLECTION)
                .forEach(collectionMigrationTask -> {
                    if (markInProcess(collectionMigrationTask)) {
                        try {
                            logger.info("Migrating Collection: task - {}, path - {}", collectionMigrationTask.getId(),
                                    collectionMigrationTask.getPath());

                            // Get the System generated metadata.
                            HpcSystemGeneratedMetadata metadata = metadataService
                                    .getCollectionSystemGeneratedMetadata(collectionMigrationTask.getPath());

                            // Get the collection to be migrated.
                            HpcCollection collection = dataManagementService
                                    .getFullCollection(collectionMigrationTask.getPath(), metadata.getLinkSourcePath());
                            if (collection == null) {
                                throw new HpcException("Collection not found", HpcErrorType.INVALID_REQUEST_INPUT);
                            }

                            // Create migration tasks for all data objects under this collection
                            migrateCollection(collection, collectionMigrationTask);

                            // Mark the collection migration task - in-progress
                            collectionMigrationTask.setStatus(HpcDataMigrationStatus.IN_PROGRESS);
                            dataMigrationService.updateDataMigrationTask(collectionMigrationTask);

                        } catch (HpcException e) {
                            logger.error("Failed to migrate collection: task - {}, path - {}",
                                    collectionMigrationTask.getId(), collectionMigrationTask.getPath(), e);
                            try {
                                dataMigrationService.completeBulkMigrationTask(collectionMigrationTask, e.getMessage());

                            } catch (HpcException ex) {
                                logger.error("Failed to complete collection migration: task - {}, path - {}",
                                        collectionMigrationTask.getId(), collectionMigrationTask.getPath(), ex);
                            }
                        } finally {
                            doneProcessingDataMigrationTask(collectionMigrationTask);
                        }
                    }
                });
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void processDataObjectListMigrationReceived() throws HpcException {
        dataMigrationService
                .getDataMigrationTasks(HpcDataMigrationStatus.RECEIVED, HpcDataMigrationType.DATA_OBJECT_LIST)
                .forEach(dataObjectListMigrationTask -> {
                    if (markInProcess(dataObjectListMigrationTask)) {
                        try {
                            logger.info("Migrating Data Object List: task - {}, path - {}",
                                    dataObjectListMigrationTask.getId(),
                                    dataObjectListMigrationTask.getDataObjectPaths());

                            if (Optional.ofNullable(dataObjectListMigrationTask.getRetryFailedItemsOnly())
                                    .orElse(false)) {
                                // Retry failed items only.
                                migrateFailedItems(dataObjectListMigrationTask);

                            } else {
                                // Iterate through the data objects in the list and migrate them.
                                for (String dataObjectPath : dataObjectListMigrationTask.getDataObjectPaths()) {
                                    HpcMigrationRequestDTO migrationRequest = new HpcMigrationRequestDTO();
                                    migrationRequest.setS3ArchiveConfigurationId(
                                            dataObjectListMigrationTask.getToS3ArchiveConfigurationId());
                                    migrateDataObject(dataObjectPath, dataObjectListMigrationTask.getUserId(),
                                            dataObjectListMigrationTask.getId(), migrationRequest,
                                            dataObjectListMigrationTask.getAlignArchivePath(), null, null);
                                }
                            }

                            // Mark the collection migration task - in-progress
                            dataObjectListMigrationTask.setStatus(HpcDataMigrationStatus.IN_PROGRESS);
                            dataMigrationService.updateDataMigrationTask(dataObjectListMigrationTask);

                        } catch (HpcException e) {
                            logger.error("Failed to migrate data object list: task - {}, path - {}",
                                    dataObjectListMigrationTask.getId(),
                                    dataObjectListMigrationTask.getDataObjectPaths(), e);
                            try {
                                dataMigrationService.completeBulkMigrationTask(dataObjectListMigrationTask,
                                        e.getMessage());

                            } catch (HpcException ex) {
                                logger.error("Failed to complete data object list migration: task - {}, path - {}",
                                        dataObjectListMigrationTask.getId(),
                                        dataObjectListMigrationTask.getDataObjectPaths(), ex);
                            }
                        } finally {
                            doneProcessingDataMigrationTask(dataObjectListMigrationTask);
                        }
                    }
                });
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void processCollectionListMigrationReceived() throws HpcException {
        dataMigrationService
                .getDataMigrationTasks(HpcDataMigrationStatus.RECEIVED, HpcDataMigrationType.COLLECTION_LIST)
                .forEach(collectionListMigrationTask -> {
                    if (markInProcess(collectionListMigrationTask)) {
                        try {
                            logger.info("Migrating Collection list: task - {}, path - {}",
                                    collectionListMigrationTask.getId(),
                                    collectionListMigrationTask.getCollectionPaths());

                            // Iterate through the collections in the list and migrate them.
                            for (String collectionPath : collectionListMigrationTask.getCollectionPaths()) {
                                // Get the System generated metadata.
                                HpcSystemGeneratedMetadata metadata = metadataService
                                        .getCollectionSystemGeneratedMetadata(collectionPath);

                                // Get the collection to be migrated.
                                HpcCollection collection = dataManagementService.getFullCollection(collectionPath,
                                        metadata.getLinkSourcePath());
                                if (collection == null) {
                                    throw new HpcException("Collection not found", HpcErrorType.INVALID_REQUEST_INPUT);
                                }

                                // Create migration tasks for all data objects under this collection
                                migrateCollection(collection, collectionListMigrationTask);
                            }

                            // Mark the collection migration task - in-progress
                            collectionListMigrationTask.setStatus(HpcDataMigrationStatus.IN_PROGRESS);
                            dataMigrationService.updateDataMigrationTask(collectionListMigrationTask);

                        } catch (HpcException e) {
                            logger.error("Failed to migrate collection list: task - {}, path - {}",
                                    collectionListMigrationTask.getId(),
                                    collectionListMigrationTask.getCollectionPaths(), e);
                            try {
                                dataMigrationService.completeBulkMigrationTask(collectionListMigrationTask,
                                        e.getMessage());

                            } catch (HpcException ex) {
                                logger.error("Failed to complete collection list migration: task - {}, path - {}",
                                        collectionListMigrationTask.getId(), collectionListMigrationTask.getPath(), ex);
                            }
                        } finally {
                            doneProcessingDataMigrationTask(collectionListMigrationTask);
                        }
                    }
                });
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void processBulkMetadataUpdateMigrationReceived() throws HpcException {
        dataMigrationService
                .getDataMigrationTasks(HpcDataMigrationStatus.RECEIVED, HpcDataMigrationType.BULK_METADATA_UPDATE)
                .forEach(bulkMetadataUpdateTask -> {
                    if (markInProcess(bulkMetadataUpdateTask)) {
                        try {
                            logger.info("Processing bulk metadata update migration task - {}",
                                    bulkMetadataUpdateTask.getId());

                            // Create metadata migration tasks for all data objects under this bulk-update
                            // task.
                            for (String dataObjectPath : getBulkMetadataUpdateDataObjectPaths(bulkMetadataUpdateTask)) {
                                updateDataObjectMetadata(dataObjectPath, bulkMetadataUpdateTask);
                            }

                            // Mark the bulk metadata update task - in-progress
                            bulkMetadataUpdateTask.setStatus(HpcDataMigrationStatus.IN_PROGRESS);
                            dataMigrationService.updateDataMigrationTask(bulkMetadataUpdateTask);

                        } catch (HpcException e) {
                            logger.error("Failed to process update-bulk-metadata: task - {}",
                                    bulkMetadataUpdateTask.getId(), e);
                            try {
                                dataMigrationService.completeBulkMigrationTask(bulkMetadataUpdateTask, e.getMessage());

                            } catch (HpcException ex) {
                                logger.error("Failed to complete bulk metadata: task - {}",
                                        bulkMetadataUpdateTask.getId(), ex);
                            }
                        } finally {
                            doneProcessingDataMigrationTask(bulkMetadataUpdateTask);
                        }
                    }
                });
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void processDataObjectMetadataUpdateMigrationReceived() throws HpcException {
        dataMigrationService.getDataMigrationTasks(HpcDataMigrationStatus.RECEIVED,
                HpcDataMigrationType.DATA_OBJECT_METADATA_UPDATE).forEach(dataObjectMetadataUpdateTask -> {
            if (markInProcess(dataObjectMetadataUpdateTask)) {
                try {
                    logger.info("Updating Data Object Metadata: task - {}, path - {}",
                            dataObjectMetadataUpdateTask.getId(), dataObjectMetadataUpdateTask.getPath());
                    completeDataObjectMetadataUpdate(dataObjectMetadataUpdateTask);

                } catch (HpcException e) {
                    logger.error("Failed to update data object metadata: task - {}, path - {}",
                            dataObjectMetadataUpdateTask.getId(), dataObjectMetadataUpdateTask.getPath(), e);
                    try {
                        dataMigrationService.completeDataObjectMetadataUpdateTask(dataObjectMetadataUpdateTask,
                                HpcDataMigrationResult.FAILED, e.getMessage());

                    } catch (HpcException ex) {
                        logger.error("Failed to complete data object metadata update: task - {}, path - {}",
                                dataObjectMetadataUpdateTask.getId(), dataObjectMetadataUpdateTask.getPath(),
                                ex);
                    }
                } finally {
                    doneProcessingDataMigrationTask(dataObjectMetadataUpdateTask);
                }
            }
        });
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void completeBulkMigrationInProgress() throws HpcException {
        List<HpcDataMigrationTask> bulkMigrationTasks = new ArrayList<>();
        bulkMigrationTasks.addAll(dataMigrationService.getDataMigrationTasks(HpcDataMigrationStatus.IN_PROGRESS,
                HpcDataMigrationType.COLLECTION));
        bulkMigrationTasks.addAll(dataMigrationService.getDataMigrationTasks(HpcDataMigrationStatus.IN_PROGRESS,
                HpcDataMigrationType.DATA_OBJECT_LIST));
        bulkMigrationTasks.addAll(dataMigrationService.getDataMigrationTasks(HpcDataMigrationStatus.IN_PROGRESS,
                HpcDataMigrationType.COLLECTION_LIST));
        bulkMigrationTasks.addAll(dataMigrationService.getDataMigrationTasks(HpcDataMigrationStatus.IN_PROGRESS,
                HpcDataMigrationType.BULK_METADATA_UPDATE));
        bulkMigrationTasks.addAll(dataMigrationService.getDataMigrationTasks(HpcDataMigrationStatus.IN_PROGRESS,
                HpcDataMigrationType.BULK_AUTO_TIERING));

        bulkMigrationTasks.forEach(bulkMigrationTask -> {
            try {
                logger.info("Completing bulk migration: task - {}, type - {}", bulkMigrationTask.getId(),
                        bulkMigrationTask.getType());

                dataMigrationService.completeBulkMigrationTask(bulkMigrationTask, null);

            } catch (HpcException e) {
                logger.error("Failed to complete bulk migration: task - {}, type - {}", bulkMigrationTask.getId(),
                        bulkMigrationTask.getType(), e);
                try {
                    dataMigrationService.completeBulkMigrationTask(bulkMigrationTask, e.getMessage());

                } catch (HpcException ex) {
                    logger.error("Failed to complete bulk migration: task - {}, type - {}", bulkMigrationTask.getId(),
                            bulkMigrationTask.getType(), ex);
                }
            }
        });
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void processStagedMetadataAttributes() throws HpcException {
        dataMigrationService.getStagedMetadataAttributes().forEach(stagedMetadataAttribute -> {
            try {
                // Claim the row via an atomic conditional UPDATE (IN_PROCESS = 0 → 1).
                // Oracle's row-level locking ensures that if two nodes execute this
                // UPDATE concurrently on the same row, only one succeeds; the other
                // finds IN_PROCESS already set and updates 0 rows.
                if (!dataMigrationService.claimStagedMetadataAttribute(stagedMetadataAttribute)) {
                    logger.debug("Staged metadata {}:{} for path - {} already claimed by another node, skipping.",
                            stagedMetadataAttribute.getAttribute(), stagedMetadataAttribute.getValue(),
                            stagedMetadataAttribute.getPath());
                    return;
                }

                logger.info("Adding staged metadata {}:{} to path - {}", stagedMetadataAttribute.getAttribute(),
                        stagedMetadataAttribute.getValue(),
                        stagedMetadataAttribute.getPath());

                boolean isCollection = dataManagementService.isPathCollection(stagedMetadataAttribute.getPath());
                String configurationId = dataManagementService.findDataManagementConfigurationId(stagedMetadataAttribute.getPath());
                // Get the collection type containing the data object.
                String collectionPath = isCollection ? null : stagedMetadataAttribute.getPath().substring(0, stagedMetadataAttribute.getPath().lastIndexOf('/'));
                String collectionType = isCollection ? null : dataManagementService.getCollectionType(collectionPath);

                // Add the metadata
                dataMigrationService.addStagedMetadataAttribute(stagedMetadataAttribute, isCollection, configurationId, collectionType);

                // Delete the staged metadata after it's added to the data object/collection.
                dataMigrationService.cleanupStagedMetadataAttribute(stagedMetadataAttribute);

            } catch (HpcException e) {
                logger.error("Failed to add staged metadata {}:{} to path - {}. Error: {}", stagedMetadataAttribute.getAttribute(),
                        stagedMetadataAttribute.getValue(), stagedMetadataAttribute.getPath(), e.getMessage(), e);
            }
        });
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void processAutoTiering() throws HpcException {
        // obtain a list of HPC data management configurations which are to be included in auto-tiering scan and
        // create a task for each.
        dataManagementService.getAutoTieringDataManagementConfigurations().forEach(dataManagementConfiguration -> {
            try {
                HpcDataMigrationTask activeBulkAutoTieringTask = dataMigrationService
                        .getActiveBulkAutoTieringTask(dataManagementConfiguration.getId());
                if (activeBulkAutoTieringTask != null) {
                    logger.info(
                            "Skipping bulk auto-tiering for data management configuration: {}. Task {} is still active [{}]",
                            dataManagementConfiguration.getId(), activeBulkAutoTieringTask.getId(),
                            activeBulkAutoTieringTask.getStatus());
                    return;
                }

                logger.info("Create bulk auto-tiering task for data management configuration: {}",
                        dataManagementConfiguration.getId());
                dataMigrationService.createBulkAutoTieringTask(dataManagementConfiguration.getId(),
                        dataManagementConfiguration.getS3UploadConfigurationId(),
                        dataManagementConfiguration.getS3AutoTieringConfigurationId(),
                        securityService.getRequestInvoker().getDataManagementAccount().getUsername());

            } catch (HpcException e) {
                logger.error("Failed to process auto-tiering for data management configuration: {}",
                        dataManagementConfiguration.getId(), e);
            }
        });
    }

    @Override
    public HpcMigrationResponseDTO processAutoTiering(String configurationId) throws HpcException {
        // Validate configuration ID is not null or empty
        if (StringUtils.isEmpty(configurationId)) {
            throw new HpcException("Invalid configuration ID: null or empty",
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }

        // Validate the configuration ID is included in the IDs that are configured for auto-tiering
        boolean isAutoTieringEnabled = dataManagementService.getAutoTieringDataManagementConfigurations()
                .stream()
                .anyMatch(config -> configurationId.equals(config.getId()));

        if (!isAutoTieringEnabled) {
            throw new HpcException("Configuration ID " + configurationId + " doesn't exist or is not configured for auto-tiering",
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }

        // Get the specific data management configuration
        var dataManagementConfiguration = dataManagementService.getDataManagementConfiguration(configurationId);
        if (dataManagementConfiguration == null) {
            throw new HpcException("Data management configuration not found for ID: " + configurationId,
                    HpcErrorType.UNEXPECTED_ERROR);
        }

        // Validate there is no active bulk auto-tiering task for this configuration.
        HpcDataMigrationTask activeBulkAutoTieringTask = dataMigrationService
                .getActiveBulkAutoTieringTask(configurationId);
        if (activeBulkAutoTieringTask != null) {
            throw new HpcException("Bulk auto-tiering task " + activeBulkAutoTieringTask.getId()
                    + " is still active for configuration ID " + configurationId,
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }

        // Process auto-tiering for the specific configuration
        logger.info("Create bulk auto-tiering task for data management configuration ID: {}", configurationId);
        HpcDataMigrationTask migrationTask = dataMigrationService.createBulkAutoTieringTask(
                dataManagementConfiguration.getId(),
                dataManagementConfiguration.getS3UploadConfigurationId(),
                dataManagementConfiguration.getS3AutoTieringConfigurationId(),
                securityService.getRequestInvoker().getNciAccount().getUserId());

        // Create and return the migration response with task ID
        HpcMigrationResponseDTO migrationResponse = new HpcMigrationResponseDTO();
        migrationResponse.setTaskId(migrationTask.getId());
        return migrationResponse;
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void processBulkAutoTieringMigrationReceived() throws HpcException {
        dataMigrationService
                .getDataMigrationTasks(HpcDataMigrationStatus.RECEIVED, HpcDataMigrationType.BULK_AUTO_TIERING)
                .forEach(bulkAutoTieringTask -> {
                    if (markInProcess(bulkAutoTieringTask)) {
                        try {
                            logger.info("Processing bulk auto-tiering migration task - {}",
                                    bulkAutoTieringTask.getId());

                            // Get data objects eligible for auto-tiering and create individual migration tasks
                            processBulkAutoTieringMigration(bulkAutoTieringTask);

                            // Mark the bulk metadata update task - in-progress
                            bulkAutoTieringTask.setStatus(HpcDataMigrationStatus.IN_PROGRESS);
                            dataMigrationService.updateDataMigrationTask(bulkAutoTieringTask);

                        } catch (HpcException e) {
                            logger.error("Failed to process bulk auto-tiering: task - {}",
                                    bulkAutoTieringTask.getId(), e);
                            try {
                                dataMigrationService.completeBulkMigrationTask(bulkAutoTieringTask, e.getMessage());

                            } catch (HpcException ex) {
                                logger.error("Failed to complete bulk auto-tiering: task - {}",
                                        bulkAutoTieringTask.getId(), ex);
                            }
                        } finally {
                            doneProcessingDataMigrationTask(bulkAutoTieringTask);
                        }
                    }
                });
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void processDataObjectAutoTieringMigrationReceived() throws HpcException {
        dataMigrationService
                .getDataMigrationTasks(HpcDataMigrationStatus.AUTO_TIERING_RECEIVED, HpcDataMigrationType.DATA_OBJECT)
                .forEach(dataObjectMigrationTask -> {
                    if (markInProcess(dataObjectMigrationTask)) {
                        try {
                            logger.info("Registering auto-tiering data object: task - {}, path - {}",
                                    dataObjectMigrationTask.getId(), dataObjectMigrationTask.getPath());

                            // Build the registration request using archive linking to the external archive location.
                            HpcDataObjectRegistrationRequestDTO registrationRequest =
                                    buildAutoTieringRegistrationRequest(dataObjectMigrationTask);

                            // Register the data object in DME using archive linking.
                            dataManagementBusService.registerDataObject(
                                    dataObjectMigrationTask.getPath(),
                                    registrationRequest,
                                    null,
                                    dataObjectMigrationTask.getUserId(),
                                    null, // TODO: map user name if needed
                                    dataObjectMigrationTask.getConfigurationId(),
                                    false);

                            // Registration succeeded - transition task status to RECEIVED
                            // so processDataObjectMigrationReceived() picks it up for the S3 transfer.
                            dataObjectMigrationTask.setStatus(HpcDataMigrationStatus.RECEIVED);
                            dataMigrationService.updateDataMigrationTask(dataObjectMigrationTask);

                        } catch (HpcException e) {
                            logger.error("Failed to register auto-tiering data object: task - {}, path - {}",
                                    dataObjectMigrationTask.getId(), dataObjectMigrationTask.getPath(), e);
                            try {
                                dataMigrationService.completeDataObjectMigrationTask(dataObjectMigrationTask,
                                        HpcDataMigrationResult.FAILED, e.getMessage(), null, null);

                            } catch (HpcException ex) {
                                logger.error("Failed to complete auto-tiering data object migration: task - {}, path - {}",
                                        dataObjectMigrationTask.getId(), dataObjectMigrationTask.getPath(), ex);
                            }
                        } finally {
                            doneProcessingDataMigrationTask(dataObjectMigrationTask);
                        }
                    }
                });
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void assignMigrationServer() throws HpcException {
        dataMigrationService.assignDataMigrationTasks();
    }

    @Override
    @HpcExecuteAsSystemAccount
    public void restartDataMigrationTasks() throws HpcException {
        dataMigrationService.resetMigrationTasksInProcess();
    }

    // ---------------------------------------------------------------------//
    // Helper Methods
    // ---------------------------------------------------------------------//

    /**
     * Validate a data object migration request
     *
     * @param path                  The data object path.
     * @param migrationRequest      The migration request.
     * @param alignArchivePath      If true, the file is moved within its current
     *                              archive to align w/ the iRODs path.
     * @param metadataUpdateRequest true if this is a metadata update request, false
     *                              if it's data migration request.
     * @return The data object system metadata
     * @throws HpcException If the request is invalid.
     */
    private HpcSystemGeneratedMetadata validateDataObjectMigrationRequest(String path,
                                                                          HpcMigrationRequestDTO migrationRequest, boolean alignArchivePath, boolean metadataUpdateRequest)
            throws HpcException {

        // Validate the following:
        // 1. Path is not empty.
        // 2. Migration request is not empty.
        // 3. Data Object exists.
        // 4. Migration is not supported for links.
        // 5. Migration is supported only from S3 archive to S3 Archive.
        // 6. Data Object is archived (i.e. registration completed).
        // 7. The source-size system metadata is available.

        if (!metadataUpdateRequest) {
            validateMigrationRequest(path, migrationRequest, alignArchivePath);
        }

        // Get the System generated metadata.
        HpcSystemGeneratedMetadata metadata = metadataService.getDataObjectSystemGeneratedMetadata(path);

        if (!StringUtils.isEmpty(metadata.getLinkSourcePath())) {
            throw new HpcException("Migration request is not supported for soft-links",
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }

        // Migration supported only from S3 archive.
        if (metadata.getDataTransferType() == null || !metadata.getDataTransferType().equals(HpcDataTransferType.S_3)) {
            throw new HpcException("Migration request is not supported from POSIX based file system archive",
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }

        // Validate the file is archived.
        HpcDataTransferUploadStatus dataTransferStatus = metadata.getDataTransferStatus();
        if (dataTransferStatus == null) {
            throw new HpcException("Unknown upload data transfer status: " + path, HpcErrorType.UNEXPECTED_ERROR);
        }
        if (!dataTransferStatus.equals(HpcDataTransferUploadStatus.ARCHIVED)
                && !dataTransferStatus.equals(HpcDataTransferUploadStatus.DELETE_REQUESTED)) {
            throw new HpcException(
                    "Data Object [" + path + "] is not in archived or soft-deleted state. It is in "
                            + metadata.getDataTransferStatus().value() + " state",
                    HpcRequestRejectReason.FILE_NOT_ARCHIVED);
        }

        // Validate a source-size system metadata is available.
        if (metadata.getSourceSize() == null) {
            throw new HpcException("Source size system-metadata is missing for data object to be migrated",
                    HpcErrorType.UNEXPECTED_ERROR);
        }

        return metadata;
    }

    /**
     * Validate a collection migration request
     *
     * @param path             The data object path.
     * @param migrationRequest The migration request.
     * @param alignArchivePath If true, the file is moved within its current archive
     *                         to align w/ the iRODs path.
     * @return The data object system metadata
     * @throws HpcException If the request is invalid.
     */
    private HpcSystemGeneratedMetadata validateCollectionMigrationRequest(String path,
                                                                          HpcMigrationRequestDTO migrationRequest, boolean alignArchivePath) throws HpcException {

        // Validate the following:
        // 1. Path is not empty.
        // 2. Migration is not supported for links.
        // 3. Migration is supported only from S3 archive to S3 Archive.
        // 4. Collection exists.
        // 5. Collection is not empty
        // 6. Collection is not linked to another collection

        validateMigrationRequest(path, migrationRequest, alignArchivePath);

        // Get the System generated metadata.
        HpcSystemGeneratedMetadata metadata = metadataService.getCollectionSystemGeneratedMetadata(path);

        logger.debug("Validating collection migration request for [{}] metadata returned - {}", path, (metadata == null ? "" : metadata.toString()));

        // Validate collection is not linked.
        if (!StringUtils.isEmpty(metadata.getLinkSourcePath())) {
            throw new HpcException("Collection is linked to: " + metadata.getLinkSourcePath(),
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }

        // Validate collection exists.
        HpcCollection collection = dataManagementService.getCollection(path, true, metadata.getLinkSourcePath());
        if (collection == null) {
            throw new HpcException("Collection doesn't exist: " + path, HpcErrorType.INVALID_REQUEST_INPUT);
        }

        // Verify data objects found under this collection.
        if (!dataManagementService.hasDataObjects(collection)) {
            // No data objects found under this collection.
            throw new HpcException("No data objects found under collection" + path, HpcErrorType.INVALID_REQUEST_INPUT);
        }

        return metadata;
    }

    /**
     * Validate a bulk migration request
     *
     * @param bulkMigrationRequest The migration request.
     * @return The data object system metadata
     * @throws HpcException If the request is invalid.
     */
    private HpcSystemGeneratedMetadata validateBulkMigrationRequest(HpcBulkMigrationRequestDTO bulkMigrationRequest)
            throws HpcException {
        if (bulkMigrationRequest == null) {
            throw new HpcException("Null migration request", HpcErrorType.INVALID_REQUEST_INPUT);
        }

        if (bulkMigrationRequest.getDataObjectPaths().isEmpty()
                && bulkMigrationRequest.getCollectionPaths().isEmpty()) {
            throw new HpcException("No data object or collection paths", HpcErrorType.INVALID_REQUEST_INPUT);
        }
        if (!bulkMigrationRequest.getDataObjectPaths().isEmpty()
                && !bulkMigrationRequest.getCollectionPaths().isEmpty()) {
            throw new HpcException("Both data object and collection paths provided",
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }

        HpcMigrationRequestDTO migrationRequest = new HpcMigrationRequestDTO();
        HpcSystemGeneratedMetadata systemGenerateMetadata = null;

        for (String path : bulkMigrationRequest.getDataObjectPaths()) {
            migrationRequest.setS3ArchiveConfigurationId(bulkMigrationRequest.getS3ArchiveConfigurationId());
            systemGenerateMetadata = validateDataObjectMigrationRequest(path, migrationRequest, false, false);
        }

        for (String path : bulkMigrationRequest.getCollectionPaths()) {
            migrationRequest.setS3ArchiveConfigurationId(bulkMigrationRequest.getS3ArchiveConfigurationId());
            systemGenerateMetadata = validateCollectionMigrationRequest(path, migrationRequest, false);
        }

        if (systemGenerateMetadata == null) {
            throw new HpcException("Could not locate system metadata", HpcErrorType.UNEXPECTED_ERROR);
        }

        // Get the System generated metadata.
        return systemGenerateMetadata;
    }

    /**
     * Validate a migration request
     *
     * @param path             The data object path.
     * @param migrationRequest The migration request.
     * @param alignArchivePath If true, the file is moved within its current archive
     *                         to align w/ the iRODs path.
     * @throws HpcException If the request is invalid.
     */
    private void validateMigrationRequest(String path, HpcMigrationRequestDTO migrationRequest,
                                          boolean alignArchivePath) throws HpcException {

        // Validate the following:
        // 1. Path is not empty.
        // 2. Migration request is not empty if alignArchivePath is false
        // 3. Migration request is empty if alignArchivePath is true
        // 3. Target S3 archive configuration exists.

        // Validate the path,
        if (StringUtils.isEmpty(path)) {
            throw new HpcException("Null / Empty path for migration", HpcErrorType.INVALID_REQUEST_INPUT);
        }

        if (!alignArchivePath) {
            // Validate the migration target S3 archive configuration.
            if (migrationRequest == null || StringUtils.isEmpty(migrationRequest.getS3ArchiveConfigurationId())) {
                throw new HpcException("Null / Empty migration request / s3ArchiveConfigurationId",
                        HpcErrorType.INVALID_REQUEST_INPUT);
            }

            try {
                // If target S3 archive configuration not found, an exception will be raised.
                dataManagementService.getS3ArchiveConfiguration(migrationRequest.getS3ArchiveConfigurationId());
            } catch (HpcException e) {
                throw new HpcException(
                        "S3 archive configuration ID not found: " + migrationRequest.getS3ArchiveConfigurationId(),
                        HpcErrorType.INVALID_REQUEST_INPUT);
            }
        } else {
            if (migrationRequest != null) {
                throw new HpcException("migration request provided w/ alignArchivePath set to true",
                        HpcErrorType.INVALID_REQUEST_INPUT);
            }
        }
    }

    /**
     * Migrate a data object. Validate the request and create a migration task.
     *
     * @param path                      The data object path.
     * @param userId                    The user ID submitted the request.
     * @param collectionMigrationTaskId (Optional) A collection migration task id
     *                                  that this data object migration is part of.
     * @param migrationRequest          The migration request.
     * @param alignArchivePath          If true, the file is moved within its
     *                                  current archive to align w/ the iRODs path.
     * @param retryTaskId               The previous task ID if this is a retry
     *                                  request.
     * @param retryUserId               The user retrying the request if this is a
     *                                  retry request.
     * @return A data migration response DTO.
     * @throws HpcException If failed to process the request.
     */
    private HpcMigrationResponseDTO migrateDataObject(String path, String userId, String collectionMigrationTaskId,
                                                      HpcMigrationRequestDTO migrationRequest, boolean alignArchivePath, String retryTaskId, String retryUserId)
            throws HpcException {
        logger.info("Migrating Data Object: path - {}, align-archive-path - {}", path, alignArchivePath);

        // Input validation.
        HpcSystemGeneratedMetadata metadata = null;
        HpcMigrationResponseDTO migrationResponse = new HpcMigrationResponseDTO();
        try {
            metadata = validateDataObjectMigrationRequest(path, migrationRequest, alignArchivePath, false);

        } catch (Exception e) {
            if (!StringUtils.isEmpty(collectionMigrationTaskId)) {
                // While processing a collection download, if a validation request invalid, we
                // create a task and complete as failed.
                HpcDataMigrationTask dataObjectMigrationTask = dataMigrationService.createDataObjectMigrationTask(path,
                        userId, null, null,
                        migrationRequest != null ? migrationRequest.getS3ArchiveConfigurationId() : null,
                        collectionMigrationTaskId, alignArchivePath, metadata != null ? metadata.getSourceSize() : null,
                        retryTaskId, retryUserId, false, null, null,
                        false, null);
                dataMigrationService.completeDataObjectMigrationTask(dataObjectMigrationTask,
                        HpcDataMigrationResult.IGNORED, "Invalid migration request: " + e.getMessage(), null, null);
                migrationResponse.setTaskId(dataObjectMigrationTask.getId());
                return migrationResponse;
            }

            throw e;
        }

        // Create a migration task.
        migrationResponse.setTaskId(dataMigrationService.createDataObjectMigrationTask(path, userId,
                metadata.getConfigurationId(), metadata.getS3ArchiveConfigurationId(),
                migrationRequest != null ? migrationRequest.getS3ArchiveConfigurationId() : null,
                collectionMigrationTaskId, alignArchivePath, metadata.getSourceSize(), retryTaskId, retryUserId, false,
                null, null, false, null).getId());

        return migrationResponse;
    }

    /**
     * Migrate a collection to another archive.
     *
     * @param path                 The collection path.
     * @param userId               The user ID submitted the request.
     * @param migrationRequest     The migration request DTO.
     * @param alignArchivePath     If true, the file is moved within its current
     *                             archive to align w/ the iRODs path.
     * @param retryTaskId          The previous task ID if this is a retry request.
     * @param retryUserId          The user retrying the request if this is a retry
     *                             request.
     * @param retryFailedItemsOnly if set to true, only failed items of 'taskId'
     *                             will be retried. Otherwise the collection will be
     *                             re-scanned for a new migration to include any
     *                             items added since the previous migration attempt.
     * @return Migration Response DTO.
     * @throws HpcException on service failure.
     */
    private HpcMigrationResponseDTO migrateCollection(String path, String userId,
                                                      HpcMigrationRequestDTO migrationRequest, boolean alignArchivePath, String retryTaskId, String retryUserId,
                                                      Boolean retryFailedItemsOnly) throws HpcException {
        // Input validation.
        HpcSystemGeneratedMetadata metadata = validateCollectionMigrationRequest(path, migrationRequest,
                alignArchivePath);

        // Create a migration task.
        HpcMigrationResponseDTO migrationResponse = new HpcMigrationResponseDTO();
        migrationResponse.setTaskId(
                dataMigrationService.createCollectionMigrationTask(path, userId, metadata.getConfigurationId(),
                        migrationRequest != null ? migrationRequest.getS3ArchiveConfigurationId() : null,
                        alignArchivePath, retryTaskId, retryUserId, retryFailedItemsOnly).getId());

        return migrationResponse;
    }

    /**
     * Migrate data objects or collections. Note: API doesn't support mixed, so user
     * expected to provide a list of data objects or a list of collections, not
     * both.
     *
     * @param migrationRequest     The migration request DTO.
     * @param userId               The user ID submitted the request.
     * @param retryTaskId          The previous task ID if this is a retry request.
     * @param retryUserId          The user retrying the request if this is a retry
     *                             request.
     * @param retryFailedItemsOnly if set to true, only failed items of 'taskId'
     *                             will be retried. Otherwise the collection will be
     *                             re-scanned for a new migration to include any
     *                             items added since the previous migration attempt.
     * @return Migration Response DTO.
     * @throws HpcException on service failure.
     */
    private HpcMigrationResponseDTO migrateDataObjectsOrCollections(HpcBulkMigrationRequestDTO migrationRequest,
                                                                    String userId, String retryTaskId, String retryUserId, Boolean retryFailedItemsOnly) throws HpcException {
        // Input validation.
        HpcSystemGeneratedMetadata metadata = validateBulkMigrationRequest(migrationRequest);

        HpcDataMigrationTask migrationTask = null;
        if (!migrationRequest.getDataObjectPaths().isEmpty()) {
            // Submit a request to migrate a list of data objects.
            migrationTask = dataMigrationService.createDataObjectsMigrationTask(migrationRequest.getDataObjectPaths(),
                    userId, metadata.getConfigurationId(), migrationRequest.getS3ArchiveConfigurationId(), retryTaskId,
                    retryUserId, retryFailedItemsOnly);

        } else {
            // Submit a request to migrate a list of collections.
            migrationTask = dataMigrationService.createCollectionsMigrationTask(migrationRequest.getCollectionPaths(),
                    userId, metadata.getConfigurationId(), migrationRequest.getS3ArchiveConfigurationId(), retryTaskId,
                    retryUserId, retryFailedItemsOnly);
        }
        // Create and return a DTO with the request receipt.
        HpcMigrationResponseDTO migrationResponse = new HpcMigrationResponseDTO();
        migrationResponse.setTaskId(migrationTask.getId());

        return migrationResponse;
    }

    /**
     * Migrate a collection. Submit a migration task for each data object under the
     * collection.
     *
     * @param collection              The collection to be migrated
     * @param collectionMigrationTask The migration task.
     * @throws HpcException If failed to process the request.
     */
    private void migrateCollection(HpcCollection collection, HpcDataMigrationTask collectionMigrationTask)
            throws HpcException {
        if (Optional.ofNullable(collectionMigrationTask.getRetryFailedItemsOnly()).orElse(false)) {
            migrateFailedItems(collectionMigrationTask);
            return;
        }

        // Iterate through the data objects in the collection and migrate them.
        for (HpcCollectionListingEntry dataObjectEntry : collection.getDataObjects()) {
            // Iterate through the data objects directly under this collection and submit a
            // migration task for each
            HpcMigrationRequestDTO migrationRequest = null;
            if (!collectionMigrationTask.getAlignArchivePath()) {
                migrationRequest = new HpcMigrationRequestDTO();
                migrationRequest.setS3ArchiveConfigurationId(collectionMigrationTask.getToS3ArchiveConfigurationId());
            }
            migrateDataObject(dataObjectEntry.getPath(), collectionMigrationTask.getUserId(),
                    collectionMigrationTask.getId(), migrationRequest, collectionMigrationTask.getAlignArchivePath(),
                    null, null);
        }

        // Iterate through the sub-collections and migrate them.
        for (HpcCollectionListingEntry subCollectionEntry : collection.getSubCollections()) {
            String subCollectionPath = subCollectionEntry.getPath();
            HpcCollection subCollection = dataManagementService.getFullCollection(subCollectionPath, null);
            if (subCollection != null) {
                // Migrate this sub-collection.
                migrateCollection(subCollection, collectionMigrationTask);
            }
        }
    }

    /**
     * Update data object metadata. Validate the request and create a migration
     * task.
     *
     * @param path                   The data object path.
     * @param bulkMetadataUpdateTask The bulk metadata update task that this data
     *                               object migration is part of.
     * @throws HpcException If failed to process the request.
     */
    private void updateDataObjectMetadata(String path, HpcDataMigrationTask bulkMetadataUpdateTask)
            throws HpcException {
        logger.info("Processing data object in a bulk metadata migration task: path - {}, bulk-metadata-task-id - {}",
                path, bulkMetadataUpdateTask.getId());

        // Input validation.
        HpcSystemGeneratedMetadata metadata = null;
        try {
            metadata = validateDataObjectMigrationRequest(path, null, false, true);

        } catch (Exception e) {
            // On error / validation failure - we create a data object metadata update task
            // and mark it ignored.
            HpcDataMigrationTask dataObjectMetadataUpdateTask = dataMigrationService.createDataObjectMigrationTask(path,
                    bulkMetadataUpdateTask.getUserId(), null, bulkMetadataUpdateTask.getFromS3ArchiveConfigurationId(),
                    bulkMetadataUpdateTask.getToS3ArchiveConfigurationId(), bulkMetadataUpdateTask.getId(), false,
                    metadata != null ? Optional.ofNullable(metadata.getSourceSize()).orElse(0L) : 0, null, null, true,
                    bulkMetadataUpdateTask.getMetadataFromArchiveFileContainerId(),
                    bulkMetadataUpdateTask.getMetadataToArchiveFileContainerId(), false, null);
            dataMigrationService.completeDataObjectMetadataUpdateTask(dataObjectMetadataUpdateTask,
                    HpcDataMigrationResult.IGNORED_METADATA_MIGRATION_TRANSFER_INCOMPLETE,
                    "Invalid metadata update request: " + e.getMessage());

            logger.error("Failed to create Data Object Metadata update task: path - {}, bulk-metadata-task-id - {}",
                    path, bulkMetadataUpdateTask.getId(), e);
            return;
        }

        // Create a migration task.
        dataMigrationService.createDataObjectMigrationTask(path, bulkMetadataUpdateTask.getUserId(),
                metadata.getConfigurationId(), bulkMetadataUpdateTask.getFromS3ArchiveConfigurationId(),
                bulkMetadataUpdateTask.getToS3ArchiveConfigurationId(), bulkMetadataUpdateTask.getId(), false,
                metadata.getSourceSize(), null, null, true,
                bulkMetadataUpdateTask.getMetadataFromArchiveFileContainerId(),
                bulkMetadataUpdateTask.getMetadataToArchiveFileContainerId(), false, null);
    }

    /**
     * Complete data object metadata update migration task. Checks if the data
     * object is present in the new S3 archive and update the system metadata
     * accordingly.
     *
     * @param dataObjectMetadataUpdateTask The data object metadata update migration
     *                                     task.
     * @throws HpcException If failed to update the metadata
     */
    private void completeDataObjectMetadataUpdate(HpcDataMigrationTask dataObjectMetadataUpdateTask)
            throws HpcException {

        // Update the task and persist.
        dataObjectMetadataUpdateTask.setStatus(HpcDataMigrationStatus.IN_PROGRESS);
        dataMigrationService.updateDataMigrationTask(dataObjectMetadataUpdateTask);

        // TODO: - insert thread pool exec here

        // Set the from/to archive locations on the task
        HpcSystemGeneratedMetadata systemGeneratedMetadata = metadataService
                .getDataObjectSystemGeneratedMetadata(dataObjectMetadataUpdateTask.getPath());
        dataObjectMetadataUpdateTask.setFromS3ArchiveLocation(systemGeneratedMetadata.getArchiveLocation());

        HpcFileLocation toS3ArchiveLocation = new HpcFileLocation();
        toS3ArchiveLocation.setFileContainerId(dataObjectMetadataUpdateTask.getMetadataToArchiveFileContainerId());
        toS3ArchiveLocation.setFileId(systemGeneratedMetadata.getArchiveLocation().getFileId());
        dataObjectMetadataUpdateTask.setToS3ArchiveLocation(toS3ArchiveLocation);

        // Validate if metadata update is needed.
        if (systemGeneratedMetadata.getS3ArchiveConfigurationId()
                .equals(dataObjectMetadataUpdateTask.getToS3ArchiveConfigurationId())
                && systemGeneratedMetadata.getArchiveLocation().getFileContainerId()
                .equals(dataObjectMetadataUpdateTask.getMetadataToArchiveFileContainerId())) {
            // The data object is already in the new archive.
            dataMigrationService.completeDataObjectMetadataUpdateTask(dataObjectMetadataUpdateTask,
                    HpcDataMigrationResult.IGNORED_METADATA_MIGRATION_TRANSFER_INCOMPLETE,
                    "data object is already in S3 archive ID: "
                            + systemGeneratedMetadata.getS3ArchiveConfigurationId());
            return;
        }

        // Locate the file in the new archive.
        HpcPathAttributes archivePathAttributes = dataTransferService.getPathAttributes(HpcDataTransferType.S_3,
                dataObjectMetadataUpdateTask.getToS3ArchiveLocation(), true,
                dataObjectMetadataUpdateTask.getConfigurationId(),
                dataObjectMetadataUpdateTask.getToS3ArchiveConfigurationId());

        // Validate the data object exists and accessible.
        if (!archivePathAttributes.getExists() || !archivePathAttributes.getIsAccessible()
                || !archivePathAttributes.getIsFile()) {
            dataMigrationService.completeDataObjectMetadataUpdateTask(dataObjectMetadataUpdateTask,
                    HpcDataMigrationResult.IGNORED_METADATA_MIGRATION_TRANSFER_INCOMPLETE,
                    ": Data object not found in new archive location - "
                            + dataObjectMetadataUpdateTask.getToS3ArchiveLocation().getFileContainerId() + " : "
                            + dataObjectMetadataUpdateTask.getToS3ArchiveLocation().getFileId());
            return;
        }

        // Validate the file size in the new archive identical to what is in the old
        // archive
        if (!dataObjectMetadataUpdateTask.getSize().equals(archivePathAttributes.getSize())) {
            dataMigrationService.completeDataObjectMetadataUpdateTask(dataObjectMetadataUpdateTask,
                    HpcDataMigrationResult.FAILED,
                    ": Data object size in new archive location (" + archivePathAttributes.getSize()
                            + ") is different than old (" + dataObjectMetadataUpdateTask.getSize() + ")"
                            + dataObjectMetadataUpdateTask.getToS3ArchiveLocation().getFileContainerId() + " : "
                            + dataObjectMetadataUpdateTask.getToS3ArchiveLocation().getFileId());
            return;
        }

        // Validate the metadata is set on the data object in the new archive.
        if (!dataTransferService.validateDataObjectMetadata(dataObjectMetadataUpdateTask.getToS3ArchiveLocation(),
                HpcDataTransferType.S_3, dataObjectMetadataUpdateTask.getConfigurationId(),
                dataObjectMetadataUpdateTask.getToS3ArchiveConfigurationId(), systemGeneratedMetadata.getObjectId(),
                systemGeneratedMetadata.getRegistrarId())) {

            dataMigrationService.completeDataObjectMetadataUpdateTask(dataObjectMetadataUpdateTask,
                    HpcDataMigrationResult.IGNORED_METADATA_MIGRATION_TRANSFER_INCOMPLETE,
                    ": Data object metadata is not set in new archive location -"
                            + dataObjectMetadataUpdateTask.getToS3ArchiveLocation().getFileContainerId() + " : "
                            + dataObjectMetadataUpdateTask.getToS3ArchiveLocation().getFileId());
            return;
        }

        // Complete the task by updating the system generated metadata (iRODS).
        dataMigrationService.completeDataObjectMetadataUpdateTask(dataObjectMetadataUpdateTask,
                HpcDataMigrationResult.COMPLETED, null);
    }

    /**
     * Mark a data migration task in-process to be worked on.
     *
     * @param dataMigrationTask The migration task to mark in-process
     * @return true if the task was claimed, or false otherwise - i.e. another
     * process/thread already working on the task.
     *
     */
    private boolean markInProcess(HpcDataMigrationTask dataMigrationTask) {
        if (Optional.ofNullable(dataMigrationTask.getInProcess()).orElse(false)) {
            logger.info("Data migration: task - {} already in-process by {}", dataMigrationTask.getId(),
                    dataMigrationTask.getServerId());
            return false;
        }

        // Try to claim the task
        try {
            logger.info("Data migration: task - {} attempting to mark in-process.", dataMigrationTask.getId());
            if (!dataMigrationService.markInProcess(dataMigrationTask, true)) {
                logger.info("Data migration: task - {} failed to mark in-process. Already in-process by {}",
                        dataMigrationTask.getId(), dataMigrationTask.getServerId());
                return false;
            }
        } catch (HpcException e) {
            logger.error("Data migration: task - {} failed to mark in-process", dataMigrationTask.getId(), e);
            return false;
        }

        logger.info("Data migration: task - {} marked in-process", dataMigrationTask.getId());
        return true;
    }

    /**
     * Done processing a migration task. Mark in-process to false
     *
     * @param dataMigrationTask The migration task to mark done processing.
     *
     */
    private void doneProcessingDataMigrationTask(HpcDataMigrationTask dataMigrationTask) {
        try {
            dataMigrationService.markInProcess(dataMigrationTask, false);

        } catch (HpcException e) {
            logger.error("Data migration: task - {} failed to mark done processing", dataMigrationTask.getId(), e);
        }
    }

    /**
     * Migrate the failed items (files) for retry of collection (bulk) migration
     * task.
     *
     * @param collectionMigrationTask The collection(bulk) migration task.
     * @throws HpcException If failed to process the request.
     */
    private void migrateFailedItems(HpcDataMigrationTask collectionMigrationTask) throws HpcException {
        if (StringUtils.isEmpty(collectionMigrationTask.getRetryTaskId())) {
            throw new HpcException("Can't migrate failed items w/o the associated retry migration task",
                    HpcErrorType.UNEXPECTED_ERROR);
        }

        for (HpcDataMigrationTaskResult failedTask : dataMigrationService
                .getDataMigrationResults(collectionMigrationTask.getRetryTaskId(), HpcDataMigrationResult.FAILED)) {
            // Iterate through the list of failed items for the bulk migration task that
            // failed, and migrate them.
            HpcMigrationRequestDTO migrationRequest = null;
            if (!collectionMigrationTask.getAlignArchivePath()) {
                migrationRequest = new HpcMigrationRequestDTO();
                migrationRequest.setS3ArchiveConfigurationId(collectionMigrationTask.getToS3ArchiveConfigurationId());
            }
            migrateDataObject(failedTask.getPath(), collectionMigrationTask.getUserId(),
                    collectionMigrationTask.getId(), migrationRequest, collectionMigrationTask.getAlignArchivePath(),
                    null, null);
        }
    }

    /**
     * Get a list of data object paths included in this bulk metadata update task.
     *
     * @param bulkMetadataUpdateTask The migration task.
     * @return A list of data object paths
     * @throws HpcException If failed to process the request.
     */
    private List<String> getBulkMetadataUpdateDataObjectPaths(HpcDataMigrationTask bulkMetadataUpdateTask)
            throws HpcException {
        // Build the compound query to identify all the data object paths to include in
        // this bulk metadata update task.
        HpcMetadataQueryLevelFilter levelFilter = new HpcMetadataQueryLevelFilter();
        levelFilter.setOperator(HpcMetadataQueryOperator.EQUAL);
        levelFilter.setLevel(1);

        HpcMetadataQuery fromS3ConfigurationIdQuery = new HpcMetadataQuery();
        fromS3ConfigurationIdQuery.setAttribute("s3_archive_configuration_id");
        fromS3ConfigurationIdQuery.setOperator(HpcMetadataQueryOperator.EQUAL);
        fromS3ConfigurationIdQuery.setValue(bulkMetadataUpdateTask.getFromS3ArchiveConfigurationId());
        fromS3ConfigurationIdQuery.setLevelFilter(levelFilter);

        HpcMetadataQuery archiveFileContainerIdQuery = new HpcMetadataQuery();
        archiveFileContainerIdQuery.setAttribute("archive_file_container_id");
        archiveFileContainerIdQuery.setOperator(HpcMetadataQueryOperator.EQUAL);
        archiveFileContainerIdQuery.setValue(bulkMetadataUpdateTask.getMetadataFromArchiveFileContainerId());
        archiveFileContainerIdQuery.setLevelFilter(levelFilter);

        HpcMetadataQuery archiveFileIdPatternQuery = new HpcMetadataQuery();
        archiveFileIdPatternQuery.setAttribute("archive_file_id");
        archiveFileIdPatternQuery.setOperator(HpcMetadataQueryOperator.LIKE);
        archiveFileIdPatternQuery.setValue(bulkMetadataUpdateTask.getMetadataArchiveFileIdPattern());
        archiveFileIdPatternQuery.setLevelFilter(levelFilter);

        HpcCompoundMetadataQuery bulkMetadataUpdateCompoundQuery = new HpcCompoundMetadataQuery();
        bulkMetadataUpdateCompoundQuery.setOperator(HpcCompoundMetadataQueryOperator.AND);
        bulkMetadataUpdateCompoundQuery.getQueries().add(fromS3ConfigurationIdQuery);
        bulkMetadataUpdateCompoundQuery.getQueries().add(archiveFileContainerIdQuery);
        if (!archiveFileIdPatternQuery.getValue().equals("%")) {
            bulkMetadataUpdateCompoundQuery.getQueries().add(archiveFileIdPatternQuery);
        }

        HpcCompoundMetadataQueryDTO bulkMetadataUpdateCompoundQueryDTO = new HpcCompoundMetadataQueryDTO();
        bulkMetadataUpdateCompoundQueryDTO.setTotalCount(true);
        bulkMetadataUpdateCompoundQueryDTO.setDetailedResponse(false);
        bulkMetadataUpdateCompoundQueryDTO.setPage(1);
        bulkMetadataUpdateCompoundQueryDTO.setPageSize(getMetadataUpdateObjectsDefaultPageSize);
        bulkMetadataUpdateCompoundQueryDTO.setCompoundQuery(bulkMetadataUpdateCompoundQuery);

        // Perform the search for the data objects to include in this metadata update
        // and use pagination to retrieve all the results.
        List<String> dataObjectPaths = new ArrayList<>();
        int totalCount = 0;
        do {
            HpcDataObjectListDTO searchResponseDTO = dataSearchBusService
                    .getDataObjects(bulkMetadataUpdateCompoundQueryDTO);
            dataObjectPaths.addAll(searchResponseDTO.getDataObjectPaths());
            bulkMetadataUpdateCompoundQueryDTO.setPage(searchResponseDTO.getPage() + 1);
            totalCount = searchResponseDTO.getTotalCount();
        } while (dataObjectPaths.size() < totalCount);

        if (dataObjectPaths.size() == 0) {
            logger.info(
                    "Bulk metadata update migration task - {} : No data objects found. s3_archive_configuration_id - {}, archive_file_container_id - {}",
                    bulkMetadataUpdateTask.getId(), bulkMetadataUpdateTask.getFromS3ArchiveConfigurationId(),
                    bulkMetadataUpdateTask.getMetadataFromArchiveFileContainerId());
        }

        return dataObjectPaths;
    }

    /**
     * Process a received bulk auto-tiering migration task.
     * This method handles the migration of files from an external archive to S3 Glacier (auto-tiering).
     * For a given DME config, It queries the files that have not been accessed
     * within the specified time period and creates an individual migration task to get them registered with DME and
     * then migrated to Glacier
     *
     * @param bulkAutoTieringTask The bulk auto-tiering migration task to process.
     * @throws HpcException If failed to process the auto-tiering migration task.
     */
    private void processBulkAutoTieringMigration(HpcDataMigrationTask bulkAutoTieringTask) throws HpcException {

        for(HpcAutoTieringDataObject autoTieringDataObject :
                dataMigrationService.getAutoTieringDataObjects(bulkAutoTieringTask.getConfigurationId(),
                                                                  bulkAutoTieringTask.getFromS3ArchiveConfigurationId())) {
            HpcDataMigrationTask dataObjectMigrationTask = dataMigrationService.createDataObjectMigrationTask(autoTieringDataObject.getPath(),
                    bulkAutoTieringTask.getUserId(), bulkAutoTieringTask.getConfigurationId(),
                    bulkAutoTieringTask.getFromS3ArchiveConfigurationId(),
                    bulkAutoTieringTask.getToS3ArchiveConfigurationId(),
                    bulkAutoTieringTask.getId(), bulkAutoTieringTask.getAlignArchivePath(),
                    autoTieringDataObject.getSize(), null, bulkAutoTieringTask.getRetryUserId(),
                    false, null, null,
                    autoTieringDataObject.getExternalArchiveFileLocation() != null, autoTieringDataObject.getExternalArchiveFileLocation());

            logger.info("Data object auto-tiering task - {}: created", dataObjectMigrationTask.getId());
        }
    }

    /**
     * Build a data object registration request for auto-tiering, using archive
     * linking to the source location in the external archive (e.g. VAST).
     *
     * @param dataObjectMigrationTask The auto-tiering migration task.
     * @return A populated {@link HpcDataObjectRegistrationRequestDTO}.
     */
    private HpcDataObjectRegistrationRequestDTO buildAutoTieringRegistrationRequest(
            HpcDataMigrationTask dataObjectMigrationTask) {

        // Point archiveLinkSource at the existing external archive location.
        HpcUploadSource archiveLinkSource = new HpcUploadSource();
        archiveLinkSource.setSourceLocation(dataObjectMigrationTask.getFromS3ArchiveLocation());

        HpcDataObjectRegistrationRequestDTO registrationRequest = new HpcDataObjectRegistrationRequestDTO();
        registrationRequest.setArchiveLinkSource(archiveLinkSource);

        // Source S3 archive of the migrated object.
        registrationRequest.setS3ArchiveConfigurationId(dataObjectMigrationTask.getFromS3ArchiveConfigurationId());

        // Create parent collections automatically if they do not yet exist.
        registrationRequest.setCreateParentCollections(true);

        // TODO: map metadata entries from the migration task if applicable.

        return registrationRequest;
    }
    
    /**
     * Get a page of migration tasks for the dashboard.
     * 
     * @param active active tasks if true, completed tasks if false
     * @param userId the user ID to filter tasks by, or null for all users
     * @param type the migration type to filter tasks by, or null for all types
     * @param statusOrResult the migration status or result to filter tasks by, or null for all statuses/results
     * @param configurationId the S3 archive configuration ID to filter tasks by, or null for all configurations
     * @param createdFrom the start of the creation date range to filter tasks by, or null for no lower bound
     * @param createdTo the end of the creation date range to filter tasks by, or null for no upper bound
     * @param summaryFilter the summary filter to apply to the tasks, or null for no filter
     * @param longRunningBefore the cutoff date for long-running tasks, or null for no cutoff
     * @param offset the offset of the first task to return
     * @param limit the maximum number of tasks to return
     * @return a list of migration task statuses for the dashboard
     * @throws HpcException
     */
    private List<HpcDataMigrationTaskStatus> getDashboardTaskPage(boolean active, String userId, String type,
        String statusOrResult, String configurationId, Calendar createdFrom, Calendar createdTo,
        String summaryFilter, Calendar longRunningBefore, int offset, int limit) throws HpcException {
      if (summaryFilter == null) {
        return dataMigrationService.getDashboardMigrationTasks(active, userId, type, statusOrResult,
            configurationId, createdFrom, createdTo, offset, limit);
      }
      return dataMigrationService.getDashboardMigrationTasks(active, userId, type, statusOrResult,
          configurationId, createdFrom, createdTo, summaryFilter, longRunningBefore, offset, limit);
    }

    /**
     * Check if the given summary filter is valid for the dashboard.
     * 
     * @param summaryFilter the summary filter to check
     * @return true if the summary filter is valid, false otherwise
     */
    private boolean isDashboardSummaryFilter(String summaryFilter) {
      return summaryFilter == null || "all".equals(summaryFilter) || "completed".equals(summaryFilter)
          || "failed".equals(summaryFilter) || "long-running".equals(summaryFilter);
    }

    /**
     * Get the cutoff date for long-running tasks on the dashboard.
     * @return a Calendar object representing the cutoff date for long-running tasks (24 hours ago)
     */
    private Calendar getDashboardLongRunningCutoff() {
      Calendar cutoff = Calendar.getInstance();
      cutoff.setTimeInMillis(System.currentTimeMillis() - 24L * 60 * 60 * 1000);
      return cutoff;
    }


    /**
     * Calculate the offset for pagination of migration tasks on the dashboard.
     * 
     * @param page the page number (1-based)
     * @param pageSize the number of tasks per page
     * @return the offset for the first task to return
     * @throws HpcException
     */
    private int getDashboardPageOffset(int page, int pageSize) throws HpcException {
        if (page < 1 || pageSize < 1 || pageSize > 2000) {
            throw new HpcException("Invalid migration task page or page size", HpcErrorType.INVALID_REQUEST_INPUT);
        }
        long offset = (long) (page - 1) * pageSize;
        if (offset > Integer.MAX_VALUE) {
            throw new HpcException("Migration task page is out of range", HpcErrorType.INVALID_REQUEST_INPUT);
        }
        return (int) offset;
    }

    /**
     * Get the request invoker for the dashboard, validating the scope and user ID.
     * @param scope the scope of the dashboard request ("all" or "mine")
     * @return the request invoker for the dashboard
     * @throws HpcException
     */
    private HpcRequestInvoker getDashboardInvoker(String scope) throws HpcException {
        if (scope != null && !scope.equals("all") && !scope.equals("mine")) {
            throw new HpcException("Unknown migration task scope: " + scope, HpcErrorType.INVALID_REQUEST_INPUT);
        }
        var invoker = securityService.getRequestInvoker();
        if (invoker == null || invoker.getNciAccount() == null
                || StringUtils.isBlank(invoker.getNciAccount().getUserId())) {
            throw new HpcException("Authenticated migration task owner is unavailable",
                    HpcErrorType.INVALID_REQUEST_INPUT);
        }
        return invoker;
    }

    /**
     * Convert a migration task status to a dashboard row DTO.
     * 
     * @param taskStatus the migration task status to convert
     * @param admin whether the user is an admin (to include additional fields)
     * @return
     */
    private HpcMigrationTaskSummaryRowDTO toDashboardRow(HpcDataMigrationTaskStatus taskStatus, boolean admin) {
        return toDashboardRow(taskStatus, admin, null, false);
    }

    /**
     * Convert a migration task status to a dashboard row DTO, with optional long-running check.
     * 
     * @param taskStatus the migration task status to convert
     * @param admin whether the user is an admin (to include additional fields)
     * @param longRunningBefore the cutoff date for long-running tasks, or null to skip the check
     * @param includeLongRunning whether to include the long-running flag in the DTO
     * @return
     */
    private HpcMigrationTaskSummaryRowDTO toDashboardRow(HpcDataMigrationTaskStatus taskStatus, boolean admin,
            Calendar longRunningBefore, boolean includeLongRunning) {
        HpcMigrationTaskSummaryRowDTO row = new HpcMigrationTaskSummaryRowDTO();
        row.setActive(taskStatus.getInProgress());
        HpcFileLocation recordedSource;
        HpcFileLocation recordedTarget;
        String metadataSourceBucket;
        String metadataTargetBucket;
        if (taskStatus.getInProgress()) {
            HpcDataMigrationTask task = taskStatus.getTask();
            recordedSource = task.getFromS3ArchiveLocation();
            recordedTarget = task.getToS3ArchiveLocation();
            metadataSourceBucket = task.getMetadataFromArchiveFileContainerId();
            metadataTargetBucket = task.getMetadataToArchiveFileContainerId();
            row.setTaskId(task.getId());
            row.setParentTaskId(task.getParentId());
            row.setType(task.getType() != null ? task.getType().value() : null);
            row.setTypeLabel(getMigrationTypeLabel(task.getType(), task.getAlignArchivePath()));
            row.setAlignArchivePath(task.getAlignArchivePath());
            row.setStatus(task.getStatus() != null ? task.getStatus().value() : null);
            row.setUserId(admin ? task.getUserId() : null);
            row.setPath(task.getPath());
            row.setSourceConfigurationId(task.getFromS3ArchiveConfigurationId());
            row.setTargetConfigurationId(task.getToS3ArchiveConfigurationId());
            row.setCreated(task.getCreated());
            row.setSize(task.getSize());
            row.setPercentComplete(task.getPercentComplete());
            if (includeLongRunning) {
                row.setLongRunning(isLongRunningTask(task, longRunningBefore));
            }
            row.setServerId(admin ? task.getServerId() : null);
            if (admin) {
                row.setRetryTaskId(task.getRetryTaskId());
                row.setRetryUserId(task.getRetryUserId());
            }
        } else {
            HpcDataMigrationTaskResult result = taskStatus.getResult();
            recordedSource = result.getFromS3ArchiveLocation();
            recordedTarget = result.getToS3ArchiveLocation();
            metadataSourceBucket = result.getMetadataFromArchiveFileContainerId();
            metadataTargetBucket = result.getMetadataToArchiveFileContainerId();
            row.setTaskId(result.getId());
            row.setParentTaskId(result.getParentId());
            row.setType(result.getType() != null ? result.getType().value() : null);
            row.setTypeLabel(getMigrationTypeLabel(result.getType(), result.getAlignArchivePath()));
            row.setAlignArchivePath(result.getAlignArchivePath());
            row.setResult(result.getResult() != null ? result.getResult().value() : null);
            row.setUserId(admin ? result.getUserId() : null);
            row.setPath(result.getPath());
            row.setSourceConfigurationId(result.getFromS3ArchiveConfigurationId());
            row.setTargetConfigurationId(result.getToS3ArchiveConfigurationId());
            row.setCreated(result.getCreated());
            row.setCompleted(result.getCompleted());
            row.setSize(result.getSize());
            if (includeLongRunning) {
                row.setLongRunning(false);
            }
            row.setServerId(admin ? result.getServerId() : null);
            if (admin) {
                row.setRetryTaskId(result.getRetryTaskId());
                row.setRetryUserId(result.getRetryUserId());
                row.setErrorMessage(result.getMessage());
            } else if (HpcDataMigrationResult.FAILED.equals(result.getResult())) {
                row.setErrorMessage("Migration failed");
            }
        }
        HpcDataTransferConfiguration source = getDashboardArchiveConfiguration(row.getSourceConfigurationId());
        HpcFileLocation sourceLocation = source != null ? getArchiveLocation(source) : null;
        row.setSourceBucket(getDashboardBucket(recordedSource, metadataSourceBucket, sourceLocation));
        row.setSourceObjectId(getDashboardObjectId(recordedSource,
                StringUtils.isBlank(metadataSourceBucket) ? sourceLocation : null));
        if (source != null) {
            row.setSourceStorageClass(StringUtils.trimToNull(source.getStorageClass()));
            row.setSourcePosixPath(getArchivePosixPath(source));
        }
        HpcDataTransferConfiguration target = getDashboardArchiveConfiguration(row.getTargetConfigurationId());
        HpcFileLocation targetLocation = target != null ? getArchiveLocation(target) : null;
        row.setTargetBucket(getDashboardBucket(recordedTarget, metadataTargetBucket, targetLocation));
        row.setTargetObjectId(getDashboardObjectId(recordedTarget,
                StringUtils.isBlank(metadataTargetBucket) ? targetLocation : null));
        if (target != null) {
            row.setTargetStorageClass(StringUtils.trimToNull(target.getStorageClass()));
            row.setTargetPosixPath(getArchivePosixPath(target));
        }
        return row;
    }

    /**
     * Get the dashboard bucket name from the recorded location, metadata bucket, or configured location.
     * 
     * @param recorded the recorded file location from the migration task
     * @param metadataBucket the metadata bucket name from the migration task
     * @param configured the configured file location from the S3 archive configuration
     * @return the bucket name to display on the dashboard
     */
    private String getDashboardBucket(HpcFileLocation recorded, String metadataBucket, HpcFileLocation configured) {
        return StringUtils.firstNonBlank(
                recorded != null ? StringUtils.trimToNull(recorded.getFileContainerId()) : null,
                StringUtils.trimToNull(metadataBucket),
                configured != null ? StringUtils.trimToNull(configured.getFileContainerId()) : null);
    }

    /**
     * Get the dashboard object ID from the recorded location or configured location.
     * 
     * @param recorded the recorded file location from the migration task
     * @param configured the configured file location from the S3 archive configuration
     * @return the object ID to display on the dashboard
     */
    private String getDashboardObjectId(HpcFileLocation recorded, HpcFileLocation configured) {
        return StringUtils.firstNonBlank(recorded != null ? StringUtils.trimToNull(recorded.getFileId()) : null,
                configured != null ? StringUtils.trimToNull(configured.getFileId()) : null);
    }

    /**
     * Check if a migration task is considered long-running based on its creation date and status.
     * 
     * @param task the migration task to check
     * @param cutoff the cutoff date for long-running tasks
     * @return true if the task is long-running, false otherwise
     */
    private boolean isLongRunningTask(HpcDataMigrationTask task, Calendar cutoff) {
        return task.getCreated() != null && cutoff != null && task.getCreated().compareTo(cutoff) <= 0
                && (HpcDataMigrationStatus.RECEIVED.equals(task.getStatus())
                        || HpcDataMigrationStatus.AUTO_TIERING_RECEIVED.equals(task.getStatus())
                        || HpcDataMigrationStatus.IN_PROGRESS.equals(task.getStatus()));
    }

    /**
     * Get the S3 archive configuration for the dashboard based on the configuration ID.
     * @param configurationId the S3 archive configuration ID to look up
     * @return the S3 archive configuration, or null if not found or if the ID is blank
     */
    private HpcDataTransferConfiguration getDashboardArchiveConfiguration(String configurationId) {
        if (StringUtils.isBlank(configurationId)) {
            return null;
        }
        try {
            return dataManagementService.getS3ArchiveConfiguration(configurationId);
        } catch (HpcException e) {
            logger.debug("Migration dashboard could not resolve S3 archive configuration {}", configurationId);
            return null;
        }
    }

    /**
     * Get the archive location (bucket and object ID) from the S3 archive configuration.
     * 
     * @param configuration the S3 archive configuration to extract the location from
     * @return the archive location, or null if not available
     */
    private HpcFileLocation getArchiveLocation(HpcDataTransferConfiguration configuration) {
        return configuration.getBaseArchiveDestination() != null
                ? configuration.getBaseArchiveDestination().getFileLocation()
                : null;
    }

    /**
     * Get the POSIX path from the S3 archive configuration if it is an external storage.
     * 
     * @param configuration the S3 archive configuration to extract the POSIX path from
     * @return the POSIX path, or null if not available or not external storage
     */
    private String getArchivePosixPath(HpcDataTransferConfiguration configuration) {
        return Boolean.TRUE.equals(configuration.getExternalStorage())
                ? StringUtils.trimToNull(configuration.getPosixPath())
                : null;
    }

    /**
     * Get a human-readable label for the migration type, optionally considering whether the archive path is aligned.
     * @param type the migration type to get the label for
     * @param alignArchivePath whether the archive path is aligned (affects the label for certain types)
     * @return the human-readable label for the migration type, or null if the type is null
     */
    private String getMigrationTypeLabel(HpcDataMigrationType type, Boolean alignArchivePath) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case BULK_AUTO_TIERING -> "Auto-Tiering";
            case BULK_METADATA_UPDATE, DATA_OBJECT_METADATA_UPDATE -> "Metadata Update";
            case DATA_OBJECT, DATA_OBJECT_LIST, COLLECTION, COLLECTION_LIST ->
                    Boolean.TRUE.equals(alignArchivePath) ? "Move / Rename" : type.value();
        };
    }

    /**
     * Check if the given type is a valid migration type.
     * 
     * @param type the migration type to check
     * @return true if the type is a valid migration type, false otherwise
     */
    private boolean isMigrationType(String type) {
        for (HpcDataMigrationType migrationType : HpcDataMigrationType.values()) {
            if (migrationType.value().equals(type)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Check if the given value is a valid migration status or result.
     *  
     * @param value the migration status or result to check
     * @return true if the value is a valid migration status or result, false otherwise
     */
    private boolean isMigrationState(String value) {
        for (HpcDataMigrationStatus status : HpcDataMigrationStatus.values()) {
            if (status.value().equals(value)) {
                return true;
            }
        }
        for (HpcDataMigrationResult result : HpcDataMigrationResult.values()) {
            if (result.value().equals(value)) {
                return true;
            }
        }
        return false;
    }

}
