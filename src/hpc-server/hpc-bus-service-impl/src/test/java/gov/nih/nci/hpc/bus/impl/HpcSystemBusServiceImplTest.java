package gov.nih.nci.hpc.bus.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import gov.nih.nci.hpc.bus.HpcDataManagementBusService;
import gov.nih.nci.hpc.domain.datamanagement.HpcCollection;
import gov.nih.nci.hpc.domain.datamanagement.HpcCollectionListingEntry;
import gov.nih.nci.hpc.domain.datamanagement.HpcDataObject;
import gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes;
import gov.nih.nci.hpc.domain.datamanagement.HpcDataObjectRegistrationTaskItem;
import gov.nih.nci.hpc.domain.datatransfer.HpcCollectionDownloadTask;
import gov.nih.nci.hpc.domain.datatransfer.HpcCollectionDownloadTaskItem;
import gov.nih.nci.hpc.domain.datatransfer.HpcCollectionDownloadTaskStatus;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus;
import gov.nih.nci.hpc.domain.datatransfer.HpcDownloadResult;
import gov.nih.nci.hpc.domain.datatransfer.HpcDownloadTaskType;
import gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation;
import gov.nih.nci.hpc.domain.datatransfer.HpcS3DownloadDestination;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.model.HpcBulkDataObjectRegistrationItem;
import gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataObjectDownloadResponseDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcBulkDataObjectRegistrationResponseDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcDataObjectRegistrationItemDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcDownloadRequestDTO;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.service.HpcDataManagementSecurityService;
import gov.nih.nci.hpc.service.HpcDataManagementService;
import gov.nih.nci.hpc.service.HpcDataTransferService;
import gov.nih.nci.hpc.service.HpcEventService;
import gov.nih.nci.hpc.service.HpcMetadataService;
import gov.nih.nci.hpc.service.HpcNotificationService;
import gov.nih.nci.hpc.service.HpcSecurityService;
import gov.nih.nci.hpc.service.HpcSystemAccountFunctionNoReturn;

class HpcSystemBusServiceImplTest {

    // Mocks the dependencies
    @Mock
    private HpcMetadataService metadataService;
    @Mock
    private HpcDataTransferService dataTransferService;
    @Mock
    private HpcDataManagementService dataManagementService;
    @Mock
    private HpcDataManagementBusService dataManagementBusService;
    @Mock
    private HpcNotificationService notificationService;
    @Mock
    private HpcSecurityService securityService;
    @Mock
    private HpcDataManagementSecurityService dataManagementSecurityService;
    @Mock
    private HpcEventService eventService;

    // The bus service under test.
    @InjectMocks
    private HpcSystemBusServiceImpl service;
    
    private AutoCloseable closeable;

    @BeforeEach
    void setUp() {
        closeable = MockitoAnnotations.openMocks(this);
    }
    
    @AfterEach
    void tearDown() throws Exception {
        closeable.close();
    }
    
    /*
     * Test Case: originalPath input is null. 
     * Expected: true returned from canRemoveDeletedDataObject
     */
    @Test
    void testCanRemoveDeletedDataObject_OriginalPathNull() throws HpcException {
        // If originalPath is null, should return true
        
        assertTrue(service.canRemoveDeletedDataObject("somePath", null));
    }
    
    /*
     * Test Case: The archive path exist and different from originalPath. 
     * Expected: true returned from canRemoveDeletedDataObject
     */
    @Test
    void testCanRemoveDeletedDataObject_WithDiffArchivePathFromOriginalPath() throws HpcException {
      
        // Test case where a record exist in original path but the archive file is different, should return true
        HpcSystemGeneratedMetadata somePathMetadata = new HpcSystemGeneratedMetadata();
        HpcFileLocation someArchiveLocation = new HpcFileLocation();
        someArchiveLocation.setFileId("someArchivePath");
        somePathMetadata.setArchiveLocation(someArchiveLocation);
        doReturn(somePathMetadata).when(metadataService).getDataObjectSystemGeneratedMetadata("somePath");
        
        HpcSystemGeneratedMetadata originalPathMetadata = new HpcSystemGeneratedMetadata();
        HpcFileLocation originalArchiveLocation = new HpcFileLocation();
        originalArchiveLocation.setFileId("originalArchivePath");
        originalPathMetadata.setArchiveLocation(originalArchiveLocation);
        doReturn(originalPathMetadata).when(metadataService).getDataObjectSystemGeneratedMetadata("originalPath");
        
        
        HpcPathAttributes somePathAttributes = new HpcPathAttributes();
        somePathAttributes.setExists(true);
        somePathAttributes.setIsFile(true);
        doReturn(somePathAttributes).when(dataTransferService).getPathAttributes(any(),any(),anyBoolean(),any(),any());
        
        doNothing().when(notificationService).sendNotification(any());
        
        assertTrue(service.canRemoveDeletedDataObject("somePath", "originalPath"));
    }
    
    /*
     * Test Case: The archive path exist and is the same am originalPath. 
     * Expected: false returned from canRemoveDeletedDataObject
     */
    @Test
    void testCanRemoveDeletedDataObject_WithSameArchivePathAsOriginalPath() throws HpcException {
      
        // Test case where a record exist in original path and the archive file points to the same, should return false
        HpcSystemGeneratedMetadata somePathMetadata = new HpcSystemGeneratedMetadata();
        HpcFileLocation someArchiveLocation = new HpcFileLocation();
        someArchiveLocation.setFileId("someArchivePath");
        somePathMetadata.setArchiveLocation(someArchiveLocation);
        doReturn(somePathMetadata).when(metadataService).getDataObjectSystemGeneratedMetadata("somePath");
        
        HpcSystemGeneratedMetadata originalPathMetadata = new HpcSystemGeneratedMetadata();
        HpcFileLocation originalArchiveLocation = new HpcFileLocation();
        originalArchiveLocation.setFileId("someArchivePath");
        originalPathMetadata.setArchiveLocation(originalArchiveLocation);
        doReturn(originalPathMetadata).when(metadataService).getDataObjectSystemGeneratedMetadata("originalPath");
        
        
        HpcPathAttributes somePathAttributes = new HpcPathAttributes();
        somePathAttributes.setExists(true);
        somePathAttributes.setIsFile(true);
        doReturn(somePathAttributes).when(dataTransferService).getPathAttributes(any(),any(),anyBoolean(),any(),any());
        
        doNothing().when(notificationService).sendNotification(any());
        
        assertFalse(service.canRemoveDeletedDataObject("somePath", "originalPath"));
    }
    
    /*
     * Test Case: The record exist for originalPath but file is missing (orphaned record)
     * Expected: false returned from canRemoveDeletedDataObject
     */
    @Test
    void testCanRemoveDeletedDataObject_WithOrphanedArchivePath() throws HpcException {
      
        // Test case where a record exist in original path but the archive file is missing (orphaned record)
        HpcSystemGeneratedMetadata somePathMetadata = new HpcSystemGeneratedMetadata();
        HpcFileLocation someArchiveLocation = new HpcFileLocation();
        someArchiveLocation.setFileId("someArchivePath");
        somePathMetadata.setArchiveLocation(someArchiveLocation);
        doReturn(somePathMetadata).when(metadataService).getDataObjectSystemGeneratedMetadata("somePath");
        
        HpcSystemGeneratedMetadata originalPathMetadata = new HpcSystemGeneratedMetadata();
        HpcFileLocation originalArchiveLocation = new HpcFileLocation();
        originalArchiveLocation.setFileId("originalArchivePath");
        originalPathMetadata.setArchiveLocation(originalArchiveLocation);
        doReturn(originalPathMetadata).when(metadataService).getDataObjectSystemGeneratedMetadata("originalPath");
        
        
        HpcPathAttributes somePathAttributes = new HpcPathAttributes();
        somePathAttributes.setExists(false);
        somePathAttributes.setIsFile(false);
        doReturn(somePathAttributes).when(dataTransferService).getPathAttributes(any(),any(),anyBoolean(),any(),any());
        
        doNothing().when(notificationService).sendNotification(any());
        
        assertFalse(service.canRemoveDeletedDataObject("somePath", "originalPath"));
    }

    @Test
    void testUpdateRegistrationItemStatusSetsBytesTransferredAndPercentComplete() throws Exception {
        HpcBulkDataObjectRegistrationItem item = new HpcBulkDataObjectRegistrationItem();
        HpcDataObjectRegistrationTaskItem task = new HpcDataObjectRegistrationTaskItem();
        task.setPath("/path/to/data");
        item.setTask(task);

        when(dataManagementService.getDataObject("/path/to/data")).thenReturn(new HpcDataObject());

        HpcSystemGeneratedMetadata metadata = new HpcSystemGeneratedMetadata();
        metadata.setObjectId("object-id");
        metadata.setSourceSize(1000L);
        metadata.setDataTransferStatus(HpcDataTransferUploadStatus.IN_PROGRESS_TO_ARCHIVE);
        when(metadataService.getDataObjectSystemGeneratedMetadata("/path/to/data")).thenReturn(metadata);
        when(dataTransferService.getDataObjectUploadBytesTransferred(metadata)).thenReturn(55L);
        when(dataTransferService.getDataObjectUploadProgress(metadata)).thenReturn(6);

        Method method = HpcSystemBusServiceImpl.class.getDeclaredMethod("updateRegistrationItemStatus",
                HpcBulkDataObjectRegistrationItem.class);
        method.setAccessible(true);
        method.invoke(service, item);

        assertEquals(55L, item.getTask().getBytesTransferred());
        assertEquals(6, item.getTask().getPercentComplete());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testProcessExternalDownloadTaskCreatesDownloadItemsForReturnedFiles(boolean appendCollectionName)
            throws Exception {
        HpcCollectionDownloadTask downloadTask = collectionDownloadTask("external-task-id", "/external/collection");
        downloadTask.setType(HpcDownloadTaskType.COLLECTION);
        downloadTask.setExternalArchiveFlag(true);
        downloadTask.setAppendPathToDownloadDestination(false);
        downloadTask.setAppendCollectionNameToDownloadDestination(appendCollectionName);
        downloadTask.setS3DownloadDestination(s3DownloadDestination());
        HpcBulkDataObjectRegistrationResponseDTO registrationResponse = new HpcBulkDataObjectRegistrationResponseDTO();
        registrationResponse.getDataObjectRegistrationItems().add(
                registrationItem("/external/collection/sub1/result.txt"));
        registrationResponse.getDataObjectRegistrationItems().add(
                registrationItem("/external/collection/sub2/result.txt"));
        registrationResponse.getDataObjectRegistrationItems().add(registrationItem("/external/collection/root.txt"));
        when(dataManagementBusService.getCollectionFilesFromExternalSource(downloadTask.getPath(), downloadTask.getUserId())).thenReturn(registrationResponse);

        stubObjectDownloads(downloadTask, true);

        List<HpcCollectionDownloadTaskItem> items = invokeProcessExternalDownloadTask(downloadTask);

        assertEquals(List.of("/external/collection/sub1/result.txt", "/external/collection/sub2/result.txt",
                "/external/collection/root.txt"), items.stream().map(HpcCollectionDownloadTaskItem::getPath).toList());
        assertEquals("object-download-task-id", items.get(0).getDataObjectDownloadTaskId());
        ArgumentCaptor<HpcDownloadRequestDTO> requestCaptor = ArgumentCaptor.forClass(HpcDownloadRequestDTO.class);
        verify(dataManagementBusService, times(3)).downloadDataObject(anyString(), requestCaptor.capture(), isNull(),
            eq(downloadTask.getUserId()), isNull(), eq(false), eq(downloadTask.getId()), eq(true));
        String base = appendCollectionName ? "downloads/collection" : "downloads";
        assertEquals(List.of(base + "/sub1/result.txt", base + "/sub2/result.txt", base + "/root.txt"),
                requestCaptor.getAllValues().stream()
                        .map(request -> request.getS3DownloadDestination().getDestinationLocation().getFileId())
                        .toList());
    }

    @ParameterizedTest
    @CsvSource({
        "false, false, downloads/one.txt, downloads/two.txt",
        "true, false, downloads/external/first/one.txt, downloads/external/second/two.txt",
        "false, true, downloads/first/one.txt, downloads/second/two.txt"
    })
    void testProcessCollectionDownloadTasksSubmitsEveryExternalDataObject(boolean appendPath,
            boolean appendCollectionName, String firstDestination, String secondDestination) throws HpcException {
        HpcCollectionDownloadTask downloadTask = receivedCollectionDownloadTask();
        downloadTask.setType(HpcDownloadTaskType.DATA_OBJECT_LIST);
        downloadTask.setExternalArchiveFlag(true);
        downloadTask.setAppendPathToDownloadDestination(appendPath);
        downloadTask.setAppendCollectionNameToDownloadDestination(appendCollectionName);
        downloadTask.setS3DownloadDestination(s3DownloadDestination());
        List<String> paths = List.of("/external/first/one.txt", "/external/second/two.txt");
        downloadTask.getDataObjectPaths().addAll(paths);
        stubObjectDownloads(downloadTask, true);
        service.collectionDownloadTaskExecutor = Runnable::run;
        executeAsSystemAccount();

        service.processCollectionDownloadTasks();

        ArgumentCaptor<String> pathCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<HpcDownloadRequestDTO> requestCaptor = ArgumentCaptor.forClass(HpcDownloadRequestDTO.class);
        verify(dataManagementBusService, times(paths.size())).downloadDataObject(pathCaptor.capture(),
                requestCaptor.capture(), isNull(), eq(downloadTask.getUserId()), isNull(), eq(false),
                eq(downloadTask.getId()), eq(true));
        verifyNoMoreInteractions(dataManagementBusService);
        assertEquals(paths, pathCaptor.getAllValues());
        assertEquals(List.of(firstDestination, secondDestination), requestCaptor.getAllValues().stream()
                .map(request -> request.getS3DownloadDestination().getDestinationLocation().getFileId())
                .toList());
        verify(dataTransferService).updateCollectionDownloadTask(downloadTask);
        assertEquals(HpcCollectionDownloadTaskStatus.ACTIVE, downloadTask.getStatus());
    }

    @Test
    void testProcessCollectionDownloadTaskCompletesFailedWhenExternalListingFails() throws HpcException {
        HpcCollectionDownloadTask downloadTask = collectionDownloadTask("external-task-id", "/external/collection");
        downloadTask.setType(HpcDownloadTaskType.COLLECTION);
        downloadTask.setExternalArchiveFlag(true);
        when(dataTransferService.getCollectionDownloadTasks(HpcCollectionDownloadTaskStatus.RECEIVED, false))
            .thenReturn(List.of(downloadTask));
        when(dataManagementBusService.getCollectionFilesFromExternalSource(downloadTask.getPath(), downloadTask.getUserId()))
            .thenThrow(new HpcException("External source unavailable", HpcErrorType.DATA_TRANSFER_ERROR));
        service.collectionDownloadTaskExecutor = Runnable::run;
        executeAsSystemAccount();

        service.processCollectionDownloadTasks();

        verify(dataTransferService).completeCollectionDownloadTask(eq(downloadTask), eq(HpcDownloadResult.FAILED),
            eq("External source unavailable"), any());
        verify(dataTransferService, never()).updateCollectionDownloadTask(any());
        verify(dataManagementBusService, never()).downloadDataObject(any(), any(), any(), any(), any(),
            anyBoolean(), any(), anyBoolean());
    }

    @Test
    void testProcessExternalCollectionListListsAllCollectionsBeforeSubmittingDownloads() throws Exception {
        HpcCollectionDownloadTask downloadTask = collectionDownloadTask("external-list-task-id", "/external");
        downloadTask.setType(HpcDownloadTaskType.COLLECTION_LIST);
        downloadTask.setExternalArchiveFlag(true);
        downloadTask.getCollectionPaths().addAll(List.of("/external/first", "/external/second"));

        HpcBulkDataObjectRegistrationResponseDTO firstResponse = new HpcBulkDataObjectRegistrationResponseDTO();
        firstResponse.getDataObjectRegistrationItems().add(registrationItem("/external/first/file.txt"));
        when(dataManagementBusService.getCollectionFilesFromExternalSource("/external/first", "user-id"))
                .thenReturn(firstResponse);
        when(dataManagementBusService.getCollectionFilesFromExternalSource("/external/second", "user-id"))
                .thenThrow(new HpcException("Second collection unavailable", HpcErrorType.DATA_TRANSFER_ERROR));

        InvocationTargetException exception = assertThrows(InvocationTargetException.class,
                () -> invokeProcessExternalDownloadTask(downloadTask));

        assertEquals("Second collection unavailable", exception.getCause().getMessage());
        verify(dataManagementBusService).getCollectionFilesFromExternalSource("/external/first", "user-id");
        verify(dataManagementBusService).getCollectionFilesFromExternalSource("/external/second", "user-id");
        verify(dataManagementBusService, never()).downloadDataObject(any(), any(), any(), any(), any(),
                anyBoolean(), any(), anyBoolean());
    }

        @Test
        void testProcessInternalDownloadTaskDownloadsFilesInCollection() throws Exception {
        HpcCollectionDownloadTask downloadTask = collectionDownloadTask("internal-task-id", "/collection/root");
        downloadTask.setType(HpcDownloadTaskType.COLLECTION);
        HpcSystemGeneratedMetadata metadata = new HpcSystemGeneratedMetadata();
        when(metadataService.getCollectionSystemGeneratedMetadata("/collection/root")).thenReturn(metadata);
        when(dataManagementService.getFullCollection("/collection/root", null))
            .thenReturn(collectionWithFiles("/collection/root/file-one", "/collection/root/file-two"));
        stubObjectDownloads(downloadTask, false);

        List<HpcCollectionDownloadTaskItem> items = invokeProcessInternalDownloadTask(downloadTask);

        assertEquals(List.of("/collection/root/file-one", "/collection/root/file-two"),
            items.stream().map(HpcCollectionDownloadTaskItem::getPath).toList());
        verify(dataManagementService).getFullCollection("/collection/root", null);
        verify(dataManagementBusService, times(2)).downloadDataObject(anyString(), any(), isNull(),
            eq(downloadTask.getUserId()), isNull(), eq(false), eq(downloadTask.getId()), eq(false));
        }

        @Test
        void testProcessInternalDownloadTaskDownloadsExplicitDataObjectPaths() throws Exception {
        HpcCollectionDownloadTask downloadTask = collectionDownloadTask("data-object-task-id", "/objects");
        downloadTask.setType(HpcDownloadTaskType.DATA_OBJECT_LIST);
        downloadTask.getDataObjectPaths().addAll(List.of("/objects/one", "/objects/two"));
        stubObjectDownloads(downloadTask, false);

        List<HpcCollectionDownloadTaskItem> items = invokeProcessInternalDownloadTask(downloadTask);

        assertEquals(List.of("/objects/one", "/objects/two"),
            items.stream().map(HpcCollectionDownloadTaskItem::getPath).toList());
        verify(dataManagementBusService, times(2)).downloadDataObject(anyString(), any(), isNull(),
            eq(downloadTask.getUserId()), isNull(), eq(false), eq(downloadTask.getId()), eq(false));
        verify(metadataService, never()).getCollectionSystemGeneratedMetadata(anyString());
        }

        @Test
        void testProcessInternalDownloadTaskAggregatesCollectionListAndSetsCollectionPaths() throws Exception {
        HpcCollectionDownloadTask downloadTask = collectionDownloadTask("collection-list-task-id", "/collections");
        downloadTask.setType(HpcDownloadTaskType.COLLECTION_LIST);
        downloadTask.getCollectionPaths().addAll(List.of("/collections/one", "/collections/two"));
        HpcSystemGeneratedMetadata metadata = new HpcSystemGeneratedMetadata();
        when(metadataService.getCollectionSystemGeneratedMetadata(anyString())).thenReturn(metadata);
        when(dataManagementService.getFullCollection("/collections/one", null))
            .thenReturn(collectionWithFiles("/collections/one/file"));
        when(dataManagementService.getFullCollection("/collections/two", null))
            .thenReturn(collectionWithFiles("/collections/two/file"));
        stubObjectDownloads(downloadTask, false);

        List<HpcCollectionDownloadTaskItem> items = invokeProcessInternalDownloadTask(downloadTask);

        assertEquals(List.of("/collections/one/file", "/collections/two/file"),
            items.stream().map(HpcCollectionDownloadTaskItem::getPath).toList());
        assertEquals(List.of("/collections/one", "/collections/two"),
            items.stream().map(HpcCollectionDownloadTaskItem::getCollectionPath).toList());
        }

        @Test
        void testProcessInternalDownloadTaskThrowsWhenCollectionIsMissing() throws Exception {
        HpcCollectionDownloadTask downloadTask = collectionDownloadTask("missing-collection-task-id", "/missing");
        downloadTask.setType(HpcDownloadTaskType.COLLECTION);
        when(metadataService.getCollectionSystemGeneratedMetadata("/missing"))
            .thenReturn(new HpcSystemGeneratedMetadata());
        when(dataManagementService.getFullCollection("/missing", null)).thenReturn(null);

        InvocationTargetException exception = assertThrows(InvocationTargetException.class,
            () -> invokeProcessInternalDownloadTask(downloadTask));
        assertEquals(HpcException.class, exception.getCause().getClass());
        assertEquals("Collection not found", exception.getCause().getMessage());
        verify(dataManagementBusService, never()).downloadDataObject(anyString(), any(), any(), any(), any(),
            anyBoolean(), any(), anyBoolean());
        }

    /*
     * Test Case: Executing a collection download task as the system account fails before the task is processed.
     * Expected: The task in-process indicator is cleared, so a later run retries it.
     */
    @Test
    void testProcessCollectionDownloadTasks_SystemAccountFailureClearsInProcess() throws HpcException {
        HpcCollectionDownloadTask downloadTask = receivedCollectionDownloadTask();
        service.collectionDownloadTaskExecutor = Runnable::run;
        doThrow(new HpcException("System Data Management Account not configured", HpcErrorType.UNEXPECTED_ERROR))
                .when(securityService).executeAsSystemAccount(any(), any(HpcSystemAccountFunctionNoReturn.class));

        service.processCollectionDownloadTasks();

        verify(dataTransferService).setCollectionDownloadTaskInProgress(downloadTask.getId(), true);
        verify(dataTransferService).setCollectionDownloadTaskInProgress(downloadTask.getId(), false);
    }

    /*
     * Test Case: Executing as the system account fails after the collection download task was processed (e.g. on
     * data management disconnect).
     * Expected: The task in-process indicator is not cleared.
     */
    @Test
    void testProcessCollectionDownloadTasks_FailureAfterProcessingDoesNotClearInProcess() throws HpcException {
        HpcCollectionDownloadTask downloadTask = receivedCollectionDownloadTask();
        service.collectionDownloadTaskExecutor = Runnable::run;
        doAnswer(invocation -> {
            ((HpcSystemAccountFunctionNoReturn) invocation.getArgument(1)).execute();
            throw new IllegalStateException("Failed to disconnect from data management");
        }).when(securityService).executeAsSystemAccount(any(), any(HpcSystemAccountFunctionNoReturn.class));

        service.processCollectionDownloadTasks();

        // The task has no collections to download, so it was processed (completed as failed).
        verify(dataTransferService).completeCollectionDownloadTask(eq(downloadTask), eq(HpcDownloadResult.FAILED),
                any(), any());
        verify(dataTransferService, never()).setCollectionDownloadTaskInProgress(downloadTask.getId(), false);
        verify(dataTransferService, never()).resetCollectionDownloadTaskInProgress(any());
    }

    /*
     * Test Case: Processing a collection download task fails, and completing it as failed also fails (e.g. DB error).
     * Expected: The task is reset (in-process indicator cleared, started data object downloads canceled), so a later
     * run retries it.
     */
    @Test
    void testProcessCollectionDownloadTasks_CompletionFailureResetsInProcess() throws HpcException {
        HpcCollectionDownloadTask downloadTask = receivedCollectionDownloadTask();
        service.collectionDownloadTaskExecutor = Runnable::run;
        executeAsSystemAccount();
        doThrow(new HpcException("DB error", HpcErrorType.DATABASE_ERROR)).when(dataTransferService)
                .completeCollectionDownloadTask(eq(downloadTask), eq(HpcDownloadResult.FAILED), any(), any());

        service.processCollectionDownloadTasks();

        verify(dataTransferService).resetCollectionDownloadTaskInProgress(downloadTask.getId());
    }

    /*
     * Test Case: Processing a collection download task fails, and completing it as failed throws a runtime exception.
     * Expected: The task is reset, so a later run retries it.
     */
    @Test
    void testProcessCollectionDownloadTasks_CompletionRuntimeFailureResetsInProcess() throws HpcException {
        HpcCollectionDownloadTask downloadTask = receivedCollectionDownloadTask();
        service.collectionDownloadTaskExecutor = Runnable::run;
        executeAsSystemAccount();
        doThrow(new IllegalStateException("Unexpected failure")).when(dataTransferService)
                .completeCollectionDownloadTask(eq(downloadTask), eq(HpcDownloadResult.FAILED), any(), any());

        service.processCollectionDownloadTasks();

        verify(dataTransferService).resetCollectionDownloadTaskInProgress(downloadTask.getId());
    }

    /*
     * Test Case: The collection download task executor rejects the task (e.g. on shutdown).
     * Expected: The task in-process indicator is cleared, so a later run retries it.
     */
    @Test
    void testProcessCollectionDownloadTasks_RejectedExecutionClearsInProcess() throws HpcException {
        HpcCollectionDownloadTask downloadTask = receivedCollectionDownloadTask();
        service.collectionDownloadTaskExecutor = command -> {
            throw new RejectedExecutionException("Executor is shut down");
        };

        service.processCollectionDownloadTasks();

        verify(dataTransferService).setCollectionDownloadTaskInProgress(downloadTask.getId(), true);
        verify(dataTransferService).setCollectionDownloadTaskInProgress(downloadTask.getId(), false);
        verify(securityService, never()).executeAsSystemAccount(any(), any(HpcSystemAccountFunctionNoReturn.class));
    }

    /*
     * Test Case: Processing a collection download task fails before the task is marked in-process.
     * Expected: The task in-process indicator is not changed.
     */
    @Test
    void testProcessCollectionDownloadTasks_FailureBeforeInProcessDoesNotChangeIt() throws HpcException {
        HpcCollectionDownloadTask downloadTask = receivedCollectionDownloadTask();
        when(dataTransferService.getCollectionDownloadTasksCountByUserAndPath(downloadTask.getUserId(),
                downloadTask.getPath(), true)).thenThrow(new HpcException("DB error", HpcErrorType.DATABASE_ERROR));

        service.processCollectionDownloadTasks();

        verify(dataTransferService, never()).setCollectionDownloadTaskInProgress(any(), anyBoolean());
    }

    /*
     * Test Case: The executor rejects the first of two received collection download tasks.
     * Expected: The first task in-process indicator is cleared, and the second task is still marked in-process and
     * submitted for processing.
     */
    @Test
    void testProcessCollectionDownloadTasks_RejectedTaskDoesNotStopBatch() throws HpcException {
        HpcCollectionDownloadTask rejectedTask = collectionDownloadTask("rejected-task-id", "/collection/rejected");
        HpcCollectionDownloadTask submittedTask = collectionDownloadTask("submitted-task-id", "/collection/submitted");
        when(dataTransferService.getCollectionDownloadTasks(HpcCollectionDownloadTaskStatus.RECEIVED, false))
                .thenReturn(List.of(rejectedTask, submittedTask));
        List<Runnable> submitted = new ArrayList<>();
        AtomicInteger executions = new AtomicInteger();
        service.collectionDownloadTaskExecutor = command -> {
            if (executions.getAndIncrement() == 0) {
                throw new RejectedExecutionException("Executor queue is full");
            }
            submitted.add(command);
        };

        service.processCollectionDownloadTasks();

        verify(dataTransferService).setCollectionDownloadTaskInProgress(rejectedTask.getId(), true);
        verify(dataTransferService).setCollectionDownloadTaskInProgress(rejectedTask.getId(), false);
        verify(dataTransferService).setCollectionDownloadTaskInProgress(submittedTask.getId(), true);
        verify(dataTransferService, never()).setCollectionDownloadTaskInProgress(submittedTask.getId(), false);
        assertEquals(1, submitted.size());
    }

    /*
     * Test Case: Processing the first of two received collection download tasks fails before it is marked in-process.
     * Expected: The second task is still marked in-process and submitted for processing.
     */
    @Test
    void testProcessCollectionDownloadTasks_FailureBeforeInProcessDoesNotStopBatch() throws HpcException {
        HpcCollectionDownloadTask failedTask = collectionDownloadTask("failed-task-id", "/collection/failed");
        HpcCollectionDownloadTask submittedTask = collectionDownloadTask("submitted-task-id", "/collection/submitted");
        when(dataTransferService.getCollectionDownloadTasks(HpcCollectionDownloadTaskStatus.RECEIVED, false))
                .thenReturn(List.of(failedTask, submittedTask));
        when(dataTransferService.getCollectionDownloadTasksCountByUserAndPath(failedTask.getUserId(),
                failedTask.getPath(), true)).thenThrow(new HpcException("DB error", HpcErrorType.DATABASE_ERROR));
        List<Runnable> submitted = new ArrayList<>();
        service.collectionDownloadTaskExecutor = submitted::add;

        service.processCollectionDownloadTasks();

        verify(dataTransferService, never()).setCollectionDownloadTaskInProgress(eq(failedTask.getId()), anyBoolean());
        verify(dataTransferService).setCollectionDownloadTaskInProgress(submittedTask.getId(), true);
        assertEquals(1, submitted.size());
    }

    /**
     * Mock a single received collection download task (w/o collections to download) to be processed.
     */
    private HpcCollectionDownloadTask receivedCollectionDownloadTask() throws HpcException {
        HpcCollectionDownloadTask downloadTask = collectionDownloadTask("collection-download-task-id",
                "/collection/path");
        when(dataTransferService.getCollectionDownloadTasks(HpcCollectionDownloadTaskStatus.RECEIVED, false))
                .thenReturn(List.of(downloadTask));
        return downloadTask;
    }

    /**
     * Build a collection download task (w/o collections to download).
     */
    private HpcCollectionDownloadTask collectionDownloadTask(String id, String path) {
        HpcCollectionDownloadTask downloadTask = new HpcCollectionDownloadTask();
        downloadTask.setId(id);
        downloadTask.setUserId("user-id");
        downloadTask.setPath(path);
        downloadTask.setType(HpcDownloadTaskType.COLLECTION_LIST);
        return downloadTask;
    }

    private HpcDataObjectRegistrationItemDTO registrationItem(String path) {
        HpcDataObjectRegistrationItemDTO item = new HpcDataObjectRegistrationItemDTO();
        item.setPath(path);
        return item;
    }

    private HpcCollection collectionWithFiles(String... paths) {
        HpcCollection collection = new HpcCollection();
        for (String path : paths) {
            HpcCollectionListingEntry entry = new HpcCollectionListingEntry();
            entry.setPath(path);
            collection.getDataObjects().add(entry);
        }
        return collection;
    }

    private HpcS3DownloadDestination s3DownloadDestination() {
        HpcS3DownloadDestination destination = new HpcS3DownloadDestination();
        HpcFileLocation location = new HpcFileLocation();
        location.setFileContainerId("destination-bucket");
        location.setFileId("downloads");
        destination.setDestinationLocation(location);
        return destination;
    }

    private void stubObjectDownloads(HpcCollectionDownloadTask downloadTask, boolean externalArchiveFlag)
            throws HpcException {
        HpcDataObjectDownloadResponseDTO response = new HpcDataObjectDownloadResponseDTO();
        response.setTaskId("object-download-task-id");
        when(dataManagementBusService.downloadDataObject(anyString(), any(), isNull(), eq(downloadTask.getUserId()),
                isNull(), eq(false), eq(downloadTask.getId()), eq(externalArchiveFlag))).thenReturn(response);
    }

    @SuppressWarnings("unchecked")
    private List<HpcCollectionDownloadTaskItem> invokeProcessInternalDownloadTask(HpcCollectionDownloadTask task)
            throws Exception {
        Class<?> breakerClass = null;
        for (Class<?> nestedClass : HpcSystemBusServiceImpl.class.getDeclaredClasses()) {
            if (nestedClass.getSimpleName().equals("HpcCollectionDownloadBreaker")) {
                breakerClass = nestedClass;
                break;
            }
        }
        if (breakerClass == null) {
            throw new IllegalStateException("Collection download breaker class was not found");
        }
        java.lang.reflect.Constructor<?> breakerConstructor = breakerClass
                .getDeclaredConstructor(HpcSystemBusServiceImpl.class, String.class);
        breakerConstructor.setAccessible(true);
        Object breaker = breakerConstructor.newInstance(service, task.getId());

        Method method = HpcSystemBusServiceImpl.class.getDeclaredMethod("processInternalDownloadTask",
            HpcCollectionDownloadTask.class, breakerClass, Set.class);
        method.setAccessible(true);
        return (List<HpcCollectionDownloadTaskItem>) method.invoke(service, task, breaker, Set.of());
    }

    @SuppressWarnings("unchecked")
    private List<HpcCollectionDownloadTaskItem> invokeProcessExternalDownloadTask(HpcCollectionDownloadTask task)
            throws Exception {
        Method method = HpcSystemBusServiceImpl.class.getDeclaredMethod("processExternalDownloadTask",
                HpcCollectionDownloadTask.class);
        method.setAccessible(true);
        return (List<HpcCollectionDownloadTaskItem>) method.invoke(service, task);
    }

    /**
     * Mock executing as the system account to run the given function.
     */
    private void executeAsSystemAccount() throws HpcException {
        doAnswer(invocation -> {
            ((HpcSystemAccountFunctionNoReturn) invocation.getArgument(1)).execute();
            return null;
        }).when(securityService).executeAsSystemAccount(any(), any(HpcSystemAccountFunctionNoReturn.class));
    }
     
}