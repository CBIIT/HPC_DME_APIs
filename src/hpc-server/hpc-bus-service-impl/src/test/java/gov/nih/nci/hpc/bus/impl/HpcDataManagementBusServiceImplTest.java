package gov.nih.nci.hpc.bus.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.Spy;
import gov.nih.nci.hpc.domain.model.HpcBulkDataObjectRegistrationItem;
import gov.nih.nci.hpc.domain.model.HpcBulkDataObjectRegistrationResult;
import gov.nih.nci.hpc.domain.model.HpcBulkDataObjectRegistrationTask;
import gov.nih.nci.hpc.domain.datamanagement.HpcDataObjectRegistrationTaskItem;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcBulkDataObjectRegistrationTaskDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcBulkDataObjectRegistrationRequestDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcBulkDataObjectRegistrationResponseDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcDataObjectRegistrationItemDTO;
import gov.nih.nci.hpc.domain.datamanagement.HpcListObjectsEntry;
import gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes;
import gov.nih.nci.hpc.domain.datamanagement.HpcPathPermissions;
import gov.nih.nci.hpc.domain.datamanagement.HpcPermission;
import gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType;
import gov.nih.nci.hpc.domain.datatransfer.HpcDownloadTaskType;
import gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries;
import gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration;
import gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration;
import gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata;
import gov.nih.nci.hpc.domain.datatransfer.HpcCollectionDownloadTask;
import gov.nih.nci.hpc.domain.datatransfer.HpcUploadSource;
import gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataObjectDownloadResponseDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataObjectRegistrationResponseDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcCollectionDownloadResponseDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcBulkDataObjectDownloadRequestDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcDataObjectRegistrationRequestDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcDownloadRequestDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcCalculateTotalSizeRequestDTO;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.service.HpcDataManagementService;
import gov.nih.nci.hpc.service.HpcDataTransferService;
import gov.nih.nci.hpc.service.HpcMetadataService;
import gov.nih.nci.hpc.service.HpcNotificationService;
import gov.nih.nci.hpc.service.HpcSecurityService;
import gov.nih.nci.hpc.service.HpcSystemAccountFunctionNoReturn;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.user.HpcAuthenticationType;
import gov.nih.nci.hpc.domain.user.HpcNciAccount;
import gov.nih.nci.hpc.domain.user.HpcUserRole;
import gov.nih.nci.hpc.domain.model.HpcRequestInvoker;
import gov.nih.nci.hpc.domain.model.HpcUser;

class HpcDataManagementBusServiceImplTest {

    // Mocks the dependencies
    @Mock
    private HpcMetadataService metadataService;
    @Mock
    private HpcDataTransferService dataTransferService;
    @Mock
    private HpcNotificationService notificationService;
    @Mock
    private HpcDataManagementService dataManagementService;
    @Mock
    private HpcSecurityService securityService;

    // The bus service under test.
    @Spy
    @InjectMocks
    private HpcDataManagementBusServiceImpl service;
    
    private AutoCloseable closeable;

    @BeforeEach
    void setUp() {
        closeable = MockitoAnnotations.openMocks(this);
        setPrivateField("downloadArchiveLinkBasePath", "/download/archive");
        var invoker = mock(HpcRequestInvoker.class);
        var nciAccount = mock(HpcNciAccount.class);
        when(nciAccount.getUserId()).thenReturn("test-user");
        when(invoker.getNciAccount()).thenReturn(nciAccount);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
    }
    
    @AfterEach
    void tearDown() throws Exception {
        closeable.close();
    }
    
    /*
     * Test Case: path input is null. 
     * Expected: exception returned from deletedDataObject
     */
    @Test
    void testDeletedDataObject_PathNull() throws HpcException {
        // If originalPath is null, should throw exception
        HpcException exception = assertThrows(HpcException.class, () -> {
          service.deleteDataObject(null, false, null);
        });
        // Verify the exception message
        assertEquals("Null / empty path", exception.getMessage());
    }
    
    /*
     * Test Case: path input is empty. 
     * Expected: exception returned from deletedDataObject
     */
    @Test
    void testDeletedDataObject_PathEmpty() throws HpcException {
        // If originalPath is empty, should throw exception
        HpcException exception = assertThrows(HpcException.class, () -> {
          service.deleteDataObject("", false, null);
        });
        // Verify the exception message
        assertEquals("Null / empty path", exception.getMessage());
    }
 
    @Test
    void testDeleteDataObject_DataObjectNotFound() throws Exception {
        when(dataTransferService.getPathAttributes(any(), any(), anyBoolean(), any(), any())).thenReturn(mock(gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes.class));
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class));
        when(dataManagementService.getDataObject(anyString())).thenReturn(null);
        Exception exception = assertThrows(HpcException.class, () -> {
            service.deleteDataObject("/path/to/data", false, null);
        });
        assertEquals("Data object doesn't exist: /path/to/data", exception.getMessage());
    }

    @Test
    void testDeleteDataObject_PermissionDenied() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var globusConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration.class);
        
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn(null);
        when(sysMeta.getDataTransferStatus()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(sysMeta.getS3ArchiveConfigurationId()).thenReturn("conf");
        when(sysMeta.getArchiveLocation()).thenReturn(mock(gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation.class));
        when(dataManagementService.getS3ArchiveConfiguration(anyString())).thenReturn(globusConfig);
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.READ);
        var dataMgmConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration.class);
        var hpcArchive = mock(gov.nih.nci.hpc.domain.datatransfer.HpcArchive.class);
        when(dataMgmConfig.getGlobusConfiguration()).thenReturn(globusConfig);
        when(globusConfig.getBaseArchiveDestination()).thenReturn(hpcArchive);
        when(hpcArchive.getType()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcArchiveType.TEMPORARY_ARCHIVE);
        when(dataManagementService.getDataManagementConfiguration(anyString())).thenReturn(dataMgmConfig);
        
        var pathAttributes = mock(gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes.class);
        when(pathAttributes.getExists()).thenReturn(true);
        when(pathAttributes.getIsFile()).thenReturn(true);
        when(dataTransferService.getPathAttributes(any(), any(), anyBoolean(), any(), any())).thenReturn(pathAttributes);
        
        Exception exception = assertThrows(HpcException.class, () -> {
            service.deleteDataObject("/path/to/data", false, null);
        });
        assertEquals("Data object can only be deleted by its owner. Your permission: READ", exception.getMessage());
    }

    @Test
    void testDeleteDataObject_ArchiveNotFound() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var globusConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration.class);
        
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn(null);
        when(sysMeta.getDataTransferStatus()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(sysMeta.getConfigurationId()).thenReturn("conf");
        when(sysMeta.getS3ArchiveConfigurationId()).thenReturn("conf");
        when(sysMeta.getArchiveLocation()).thenReturn(mock(gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation.class));
        when(dataManagementService.getS3ArchiveConfiguration(anyString())).thenReturn(globusConfig);
        
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.OWN);
        var attrs = mock(gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes.class);
        when(attrs.getExists()).thenReturn(false);
        when(attrs.getIsFile()).thenReturn(false);
        when(dataTransferService.getPathAttributes(any(), any(), anyBoolean(), any(), any())).thenReturn(attrs);
        var dataMgmConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration.class);
        var hpcArchive = mock(gov.nih.nci.hpc.domain.datatransfer.HpcArchive.class);
        when(dataMgmConfig.getGlobusConfiguration()).thenReturn(globusConfig);
        when(globusConfig.getBaseArchiveDestination()).thenReturn(hpcArchive);
        when(hpcArchive.getType()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcArchiveType.TEMPORARY_ARCHIVE);
        when(dataManagementService.getDataManagementConfiguration(anyString())).thenReturn(dataMgmConfig);
       
       Exception exception = assertThrows(HpcException.class, () -> {
            service.deleteDataObject("/path/to/data", false, null);
        });
        assertTrue(exception.getMessage().contains("The data object was not found in the archive."));
    }

    @Test
    void testDeleteDataObject_HardDeleteByNonAdmin() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var globusConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration.class);
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        var attrs = mock(gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes.class);
        var dataMgmConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration.class);
        var hpcArchive = mock(gov.nih.nci.hpc.domain.datatransfer.HpcArchive.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn(null);
        when(sysMeta.getDataTransferStatus()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(sysMeta.getS3ArchiveConfigurationId()).thenReturn("conf");
        when(sysMeta.getArchiveLocation()).thenReturn(mock(gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation.class));
        when(dataManagementService.getS3ArchiveConfiguration(anyString())).thenReturn(globusConfig);
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(invoker.getUserRole()).thenReturn(HpcUserRole.USER);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.OWN);
        when(attrs.getExists()).thenReturn(true);
        when(attrs.getIsFile()).thenReturn(true);
        when(dataTransferService.getPathAttributes(any(), any(), anyBoolean(), any(), any())).thenReturn(attrs);
        when(dataManagementService.getDataManagementConfiguration(anyString())).thenReturn(dataMgmConfig);
        when(dataMgmConfig.getGlobusConfiguration()).thenReturn(globusConfig);
        when(globusConfig.getBaseArchiveDestination()).thenReturn(hpcArchive);
        when(hpcArchive.getType()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcArchiveType.ARCHIVE);
        Exception exception = assertThrows(HpcException.class, () -> {
            service.deleteDataObject("/path/to/data", true, null);
        });
        assertTrue(exception.getMessage().contains("Hard delete is permitted for system administrators only"));
    }

    @Test
    void testDeleteDataObject_HardDeleteByAdmin() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var globusConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration.class);
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        var attrs = mock(gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes.class);
        var dataMgmConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration.class);
        var hpcArchive = mock(gov.nih.nci.hpc.domain.datatransfer.HpcArchive.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn(null);
        when(sysMeta.getDataTransferStatus()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(sysMeta.getS3ArchiveConfigurationId()).thenReturn("conf");
        when(sysMeta.getArchiveLocation()).thenReturn(mock(gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation.class));
        when(dataManagementService.getS3ArchiveConfiguration(anyString())).thenReturn(globusConfig);
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(invoker.getUserRole()).thenReturn(HpcUserRole.SYSTEM_ADMIN);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.OWN);
        when(attrs.getExists()).thenReturn(true);
        when(attrs.getIsFile()).thenReturn(true);
        when(dataTransferService.getPathAttributes(any(), any(), anyBoolean(), any(), any())).thenReturn(attrs);
        when(dataManagementService.getDataManagementConfiguration(anyString())).thenReturn(dataMgmConfig);
        when(dataMgmConfig.getGlobusConfiguration()).thenReturn(globusConfig);
        when(globusConfig.getBaseArchiveDestination()).thenReturn(hpcArchive);
        when(hpcArchive.getType()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcArchiveType.ARCHIVE);
        when(dataManagementService.getDataObjectLinks(anyString())).thenReturn(java.util.Collections.emptyList());
        doNothing().when(dataManagementService).delete(anyString(), anyBoolean());
        var resp = service.deleteDataObject("/path/to/data", true, null);
        assertEquals(true, resp.getDataManagementDeleteStatus());
    }

    @Test
    void testDeleteDataObject_SoftDelete() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var globusConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration.class);
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        var attrs = mock(gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes.class);
        var dataMgmConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration.class);
        var hpcArchive = mock(gov.nih.nci.hpc.domain.datatransfer.HpcArchive.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn(null);
        when(sysMeta.getDataTransferStatus()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(sysMeta.getS3ArchiveConfigurationId()).thenReturn("conf");
        when(sysMeta.getArchiveLocation()).thenReturn(mock(gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation.class));
        when(dataManagementService.getS3ArchiveConfiguration(anyString())).thenReturn(globusConfig);
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(invoker.getUserRole()).thenReturn(HpcUserRole.USER);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.OWN);
        when(attrs.getExists()).thenReturn(true);
        when(attrs.getIsFile()).thenReturn(true);
        when(dataTransferService.getPathAttributes(any(), any(), anyBoolean(), any(), any())).thenReturn(attrs);
        when(dataManagementService.getDataManagementConfiguration(anyString())).thenReturn(dataMgmConfig);
        when(dataMgmConfig.getGlobusConfiguration()).thenReturn(globusConfig);
        when(globusConfig.getBaseArchiveDestination()).thenReturn(hpcArchive);
        when(hpcArchive.getType()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcArchiveType.ARCHIVE);
        when(dataManagementService.getDataObjectLinks(anyString())).thenReturn(java.util.Collections.emptyList());
        doNothing().when(securityService).executeAsSystemAccount(any(), any(HpcSystemAccountFunctionNoReturn.class));
        doNothing().when(dataManagementService).softDelete(anyString(), any());
        var resp = service.deleteDataObject("/path/to/data", false, null);
        assertEquals(true, resp.getDataManagementDeleteStatus());
    }

    @Test
    void testDeleteDataObject_ArchiveLinkExternalStorageMismatch() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var globusConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration.class);
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        var attrs = mock(gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes.class);
        var dataMgmConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration.class);
        var hpcArchive = mock(gov.nih.nci.hpc.domain.datatransfer.HpcArchive.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn(null);
        when(sysMeta.getDataTransferStatus()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(sysMeta.getS3ArchiveConfigurationId()).thenReturn("conf");
        when(sysMeta.getArchiveLocation()).thenReturn(mock(gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation.class));
        when(sysMeta.getDataTransferMethod()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadMethod.ARCHIVE_LINK);
        when(dataManagementService.getS3ArchiveConfiguration(anyString())).thenReturn(globusConfig);
        when(globusConfig.getExternalStorage()).thenReturn(false);
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(invoker.getUserRole()).thenReturn(HpcUserRole.SYSTEM_ADMIN);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.OWN);
        when(attrs.getExists()).thenReturn(true);
        when(attrs.getIsFile()).thenReturn(true);
        when(dataTransferService.getPathAttributes(any(), any(), anyBoolean(), any(), any())).thenReturn(attrs);
        when(dataManagementService.getDataManagementConfiguration(anyString())).thenReturn(dataMgmConfig);
        when(dataMgmConfig.getGlobusConfiguration()).thenReturn(globusConfig);
        when(globusConfig.getBaseArchiveDestination()).thenReturn(hpcArchive);
        when(hpcArchive.getType()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcArchiveType.ARCHIVE);
        Exception exception = assertThrows(HpcException.class, () -> {
            service.deleteDataObject("/path/to/data", true, null);
        });
        assertTrue(exception.getMessage().contains("Inconsistent archive link metadata and external storage configuration"));
    }

    @Test
    void testDeleteDataObject_RegisteredLinkDeletesMetadataOnly() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn("/link/source");
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(invoker.getUserRole()).thenReturn(HpcUserRole.SYSTEM_ADMIN);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.OWN);
        when(dataManagementService.getDataObjectLinks(anyString())).thenReturn(java.util.Collections.emptyList());
        doNothing().when(dataManagementService).delete(anyString(), anyBoolean());
        var resp = service.deleteDataObject("/path/to/data", true, null);
        assertEquals(true, resp.getDataManagementDeleteStatus());
    }

    @Test
    void testDeleteDataObject_GroupAdminOldFile() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var globusConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration.class);
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        var attrs = mock(gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes.class);
        var dataMgmConfig = mock(gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration.class);
        var hpcArchive = mock(gov.nih.nci.hpc.domain.datatransfer.HpcArchive.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn(null);
        when(sysMeta.getDataTransferStatus()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(sysMeta.getS3ArchiveConfigurationId()).thenReturn("conf");
        when(sysMeta.getArchiveLocation()).thenReturn(mock(gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation.class));
        when(dataManagementService.getS3ArchiveConfiguration(anyString())).thenReturn(globusConfig);
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(invoker.getUserRole()).thenReturn(HpcUserRole.GROUP_ADMIN);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.OWN);
        when(attrs.getExists()).thenReturn(true);
        when(attrs.getIsFile()).thenReturn(true);
        when(dataTransferService.getPathAttributes(any(), any(), anyBoolean(), any(), any())).thenReturn(attrs);
        when(dataMgmConfig.getGlobusConfiguration()).thenReturn(globusConfig);
        when(globusConfig.getBaseArchiveDestination()).thenReturn(hpcArchive);
        when(hpcArchive.getType()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcArchiveType.ARCHIVE);
        Calendar fileDate = Calendar.getInstance();
        fileDate.add(Calendar.DAY_OF_YEAR, -100);
        when(sysMeta.getDataTransferCompleted()).thenReturn(fileDate);
        when(dataMgmConfig.getDeletionAllowed()).thenReturn(false);
        when(dataManagementService.getDataManagementConfiguration(any())).thenReturn(dataMgmConfig);
        
        Exception exception = assertThrows(HpcException.class, () -> {
            service.deleteDataObject("/path/to/data", false, null);
        });
        assertTrue(exception.getMessage().contains("not eligible for deletion"));
    }

    @Test
    void testDeleteDataObject_DeleteLinks() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        var link = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn(null);
        when(sysMeta.getDataTransferStatus()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(sysMeta.getS3ArchiveConfigurationId()).thenReturn("conf");
        when(sysMeta.getArchiveLocation()).thenReturn(mock(gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation.class));
        when(dataManagementService.getS3ArchiveConfiguration(anyString())).thenReturn(mock(gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration.class));
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(invoker.getUserRole()).thenReturn(HpcUserRole.SYSTEM_ADMIN);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.OWN);
        when(dataManagementService.getDataObjectLinks(anyString())).thenReturn(java.util.Collections.singletonList(link));
        when(link.getAbsolutePath()).thenReturn("/link/path");
        doNothing().when(dataManagementService).delete(eq("/link/path"), anyBoolean());
        doNothing().when(dataManagementService).delete(anyString(), anyBoolean());
        
        var pathAttributes = mock(gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes.class);
        when(pathAttributes.getExists()).thenReturn(true);
        when(pathAttributes.getIsFile()).thenReturn(true);
        when(dataTransferService.getPathAttributes(any(), any(), anyBoolean(), any(), any())).thenReturn(pathAttributes);
        
        var resp = service.deleteDataObject("/path/to/data", true, null);
        assertEquals(true, resp.getLinksDeleteStatus());
    }

    @Test
    void testDeleteDataObject_DeleteLinksFailure() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        var link = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn(null);
        when(sysMeta.getDataTransferStatus()).thenReturn(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(sysMeta.getS3ArchiveConfigurationId()).thenReturn("conf");
        when(sysMeta.getArchiveLocation()).thenReturn(mock(gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation.class));
        when(dataManagementService.getS3ArchiveConfiguration(anyString())).thenReturn(mock(gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration.class));
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(invoker.getUserRole()).thenReturn(HpcUserRole.SYSTEM_ADMIN);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.OWN);
        when(dataManagementService.getDataObjectLinks(anyString())).thenReturn(java.util.Collections.singletonList(link));
        when(link.getAbsolutePath()).thenReturn("/link/path");
        
        var HpcPathAttributes = mock(gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes.class);
        when(HpcPathAttributes.getExists()).thenReturn(true);
        when(HpcPathAttributes.getIsFile()).thenReturn(true);
        when(dataTransferService.getPathAttributes(any(), any(), anyBoolean(), any(), any())).thenReturn(HpcPathAttributes);
        
        doThrow(new HpcException("Failed to delete file from datamanagement", HpcErrorType.INVALID_REQUEST_INPUT)).when(dataManagementService).delete(eq("/link/path"), anyBoolean());
        var resp = service.deleteDataObject("/path/to/data", true, null);
        assertEquals(false, resp.getLinksDeleteStatus());
        assertTrue(resp.getMessage().contains("Failed to delete file from datamanagement"));
    }

    @Test
    void testDeleteDataObject_DeleteExceptionSetsStatus() throws Exception {
        var dataObject = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        var sysMeta = mock(gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata.class);
        var invoker = mock(gov.nih.nci.hpc.domain.model.HpcRequestInvoker.class);
        var perm = mock(gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission.class);
        when(dataManagementService.getDataObject(anyString())).thenReturn(dataObject);
        when(metadataService.getDataObjectMetadataEntries(anyString(), anyBoolean())).thenReturn(mock(gov.nih.nci.hpc.domain.metadata.HpcMetadataEntries.class));
        when(metadataService.toSystemGeneratedMetadata(any())).thenReturn(sysMeta);
        when(sysMeta.getLinkSourcePath()).thenReturn("/link/source");
        when(invoker.getAuthenticationType()).thenReturn(HpcAuthenticationType.TOKEN);
        when(invoker.getUserRole()).thenReturn(HpcUserRole.SYSTEM_ADMIN);
        when(securityService.getRequestInvoker()).thenReturn(invoker);
        when(dataManagementService.getDataObjectPermission(anyString())).thenReturn(perm);
        when(perm.getPermission()).thenReturn(gov.nih.nci.hpc.domain.datamanagement.HpcPermission.OWN);
        when(dataManagementService.getDataObjectLinks(anyString())).thenReturn(java.util.Collections.emptyList());
        doThrow(new HpcException("Delete failed", HpcErrorType.INVALID_REQUEST_INPUT)).when(dataManagementService).delete(anyString(), anyBoolean());
        var resp = service.deleteDataObject("/path/to/data", true, null);
        assertEquals(false, resp.getDataManagementDeleteStatus());
        assertTrue(resp.getMessage().contains("Delete failed"));
    }

    @Test
    void testCompletedBulkRegistrationResultPreservesItemSize() throws Exception {
        HpcBulkDataObjectRegistrationResult result = new HpcBulkDataObjectRegistrationResult();
        HpcBulkDataObjectRegistrationItem registrationItem = new HpcBulkDataObjectRegistrationItem();
        HpcDataObjectRegistrationTaskItem taskItem = new HpcDataObjectRegistrationTaskItem();
        taskItem.setPath("/path/to/data");
        taskItem.setResult(true);
        taskItem.setSize(123L);
        registrationItem.setTask(taskItem);
        result.getItems().add(registrationItem);
        result.setTotalBytesTransferred(123L);

        Method method = HpcDataManagementBusServiceImpl.class.getDeclaredMethod("toBulkDataObjectRegistrationTaskDTO",
                HpcBulkDataObjectRegistrationResult.class, boolean.class);
        method.setAccessible(true);

        HpcBulkDataObjectRegistrationTaskDTO taskDTO =
                (HpcBulkDataObjectRegistrationTaskDTO) method.invoke(service, result, false);

        assertEquals(1, taskDTO.getCompletedItems().size());
        assertEquals(123L, taskDTO.getCompletedItems().get(0).getSize());
        assertEquals(123L, taskDTO.getTotalBytesTransferred());
    }

    @Test
    void testInProgressBulkRegistrationTaskPreservesItemSize() throws Exception {
        HpcBulkDataObjectRegistrationTask task = new HpcBulkDataObjectRegistrationTask();
        HpcBulkDataObjectRegistrationItem registrationItem = new HpcBulkDataObjectRegistrationItem();
        HpcDataObjectRegistrationTaskItem taskItem = new HpcDataObjectRegistrationTaskItem();
        taskItem.setPath("/path/to/data");
        taskItem.setPercentComplete(50);
        taskItem.setSize(123L);
        registrationItem.setTask(taskItem);
        task.getItems().add(registrationItem);
        task.setTotalBytesTransferred(62L);

        Method method = HpcDataManagementBusServiceImpl.class.getDeclaredMethod("toBulkDataObjectRegistrationTaskDTO",
                HpcBulkDataObjectRegistrationTask.class, boolean.class);
        method.setAccessible(true);

        HpcBulkDataObjectRegistrationTaskDTO taskDTO =
                (HpcBulkDataObjectRegistrationTaskDTO) method.invoke(service, task, false);

        assertEquals(1, taskDTO.getInProgressItems().size());
        assertEquals(123L, taskDTO.getInProgressItems().get(0).getSize());
        assertEquals(62L, taskDTO.getTotalBytesTransferred());
    }

    @Test
    void testDownloadDataObjectFromExternalSource_NullRequest() {
        HpcException exception = assertThrows(HpcException.class,
                () -> service.downloadDataObjectFromExternalSource("/external/project/file.txt", null));

        assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, exception.getErrorType());
        assertEquals("Null download request", exception.getMessage());
        verifyNoInteractions(dataManagementService, dataTransferService);
    }

    @Test
    void testDownloadDataObjectFromExternalSource_MissingBasePath() {
        setPrivateField("downloadArchiveLinkBasePath", null);
        HpcDownloadRequestDTO request = new HpcDownloadRequestDTO();

        HpcException exception = assertThrows(HpcException.class,
                () -> service.downloadDataObjectFromExternalSource("/external/project/file.txt", request));

        assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, exception.getErrorType());
        assertEquals("Download archive link base path is not configured as property: hpc.bus.downloadArchiveLinkBasePath",
                exception.getMessage());
        verifyNoInteractions(dataManagementService, dataTransferService);
    }

    @Test
    void testDownloadDataObjectFromExternalSource_NoMatchingS3Configuration() throws HpcException {
        String path = "/external/project/file.txt";
        HpcDownloadRequestDTO request = new HpcDownloadRequestDTO();
        when(dataManagementService.getS3ArchiveConfigurationForExternalPath(path)).thenReturn(null);

        HpcException exception = assertThrows(HpcException.class,
                () -> service.downloadDataObjectFromExternalSource(path, request));

        assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, exception.getErrorType());
        assertEquals("No matching S3 archive configuration found for external download path: " + path,
                exception.getMessage());
        verifyNoInteractions(dataTransferService);
        verify(service, never()).downloadDataObject(any(), any(), anyBoolean());
    }

    @ParameterizedTest(name = "path exists: {0}")
    @ValueSource(booleans = {false, true})
    void testDownloadDataObjectFromExternalSource_RejectsMissingPathOrDirectory(boolean exists)
            throws HpcException {
        String path = "/external/project";
        HpcDownloadRequestDTO request = new HpcDownloadRequestDTO();
        HpcDataTransferConfiguration configuration = new HpcDataTransferConfiguration();
        configuration.setUseS3Listing(false);
        configuration.setDataManagementConfigurationId("dm-config");
        when(dataManagementService.getS3ArchiveConfigurationForExternalPath(path)).thenReturn(configuration);
        stubExternalPathArchiveAccess();
        HpcPathAttributes attributes = new HpcPathAttributes();
        attributes.setExists(exists);
        attributes.setIsDirectory(exists);
        attributes.setIsFile(false);
        when(dataTransferService.getPathAttributes(argThat(location ->
                "External".equals(location.getFileContainerId()) && path.equals(location.getFileId()))))
                .thenReturn(attributes);

        HpcException exception = assertThrows(HpcException.class,
                () -> service.downloadDataObjectFromExternalSource(path, request));

        assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, exception.getErrorType());
        assertEquals("External download path does not exist or is not a file: " + path, exception.getMessage());
        verify(service, never()).downloadDataObject(any(), any(), anyBoolean());
    }

    @Test
    void testDownloadDataObjectFromExternalSource_ExistingS3File() throws HpcException {
        String path = "/external/project/file.txt";
        HpcDownloadRequestDTO request = new HpcDownloadRequestDTO();
        HpcDataTransferConfiguration configuration = buildExternalArchiveConfiguration(
                "s3-config", "dm-config", "/external", "bucket-a", "archive-object");
        configuration.setUseS3Listing(true);
        when(dataManagementService.getS3ArchiveConfigurationForExternalPath(path)).thenReturn(configuration);
        stubExternalPathArchiveAccess();
        HpcPathAttributes attributes = new HpcPathAttributes();
        attributes.setExists(true);
        attributes.setIsFile(true);
        when(dataTransferService.getPathAttributes(eq(HpcDataTransferType.S_3), argThat(location ->
                "bucket-a".equals(location.getFileContainerId())
                        && "archive-object/project/file.txt".equals(location.getFileId())),
                eq(false), eq("dm-config"), eq("s3-config"))).thenReturn(attributes);
        HpcDataObjectDownloadResponseDTO expectedResponse = new HpcDataObjectDownloadResponseDTO();
        doReturn(expectedResponse).when(service).downloadDataObject(path, request, true);

        HpcDataObjectDownloadResponseDTO response = service.downloadDataObjectFromExternalSource(path, request);

        assertSame(expectedResponse, response);
        verify(service).downloadDataObject(path, request, true);
    }

    @Test
    void testDownloadExternal_Success() throws Exception {
        HpcDownloadRequestDTO request = new HpcDownloadRequestDTO();
        setPrivateField("downloadArchiveLinkBasePath", "/tmp/archive");
        stubSystemAccountCallback();

        HpcDataTransferConfiguration s3Config = buildExternalArchiveConfiguration(
                "s3-config-1", "dm-config-1", "/external", "bucket-1", "archive-object/tenant");
        HpcDataManagementConfiguration dmConfig = buildDataManagementConfiguration("/irods-root");
        dmConfig.setId("dm-config-1");

        when(dataManagementService.getS3ArchiveConfigurationForExternalPath("/external/data/file.txt")).thenReturn(s3Config);
        when(dataManagementService.getDataManagementConfiguration("dm-config-1")).thenReturn(dmConfig);
        when(dataManagementService.getDataObject("/irods-root/data/file.txt")).thenReturn(null);
        when(dataManagementService.getDataObject("/tmp/archive/external/data/file.txt")).thenReturn(null);

        var user = mock(gov.nih.nci.hpc.domain.model.HpcUser.class);
        var account = mock(gov.nih.nci.hpc.domain.user.HpcNciAccount.class);
        when(account.getFirstName()).thenReturn("Test");
        when(account.getLastName()).thenReturn("User");
        when(user.getNciAccount()).thenReturn(account);
        when(securityService.getUser("test-user")).thenReturn(user);

        HpcDataObjectRegistrationResponseDTO registrationResponse = new HpcDataObjectRegistrationResponseDTO();
        registrationResponse.setRegistered(true);
        doReturn(registrationResponse).when(service).registerDataObject(
                eq("/tmp/archive/external/data/file.txt"),
                any(HpcDataObjectRegistrationRequestDTO.class),
                isNull(),
                eq("test-user"),
                eq("Test User"),
                eq("dm-config-1"),
                eq(true));

        HpcSystemGeneratedMetadata metadata = new HpcSystemGeneratedMetadata();
        metadata.setDataTransferType(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType.S_3);
        metadata.setArchiveLocation(new gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation());
        metadata.setConfigurationId("dm-config-1");
        metadata.setS3ArchiveConfigurationId("s3-config-1");
        metadata.setSourceSize(123L);
        metadata.setDataTransferStatus(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(metadataService.getDataObjectSystemGeneratedMetadata("/tmp/archive/external/data/file.txt")).thenReturn(metadata);

        gov.nih.nci.hpc.domain.datatransfer.HpcDataObjectDownloadResponse transferResponse =
                new gov.nih.nci.hpc.domain.datatransfer.HpcDataObjectDownloadResponse();
        transferResponse.setDownloadTaskId("task-123");
        transferResponse.setDestinationFile(new java.io.File("/tmp/download/file.txt"));
        transferResponse.setDestinationLocation(new gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation());
        when(dataTransferService.downloadDataObject(
                eq("/external/data/file.txt"),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                isNull(),
                eq("test-user"),
                isNull(),
                eq(true),
                isNull(),
                eq(123L),
                eq(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED),
                any(),
                eq(true))).thenReturn(transferResponse);

        HpcDataObjectDownloadResponseDTO response = invokeDownloadExternal("/external/data/file.txt", request);

        assertEquals("task-123", response.getTaskId());
        verify(dataTransferService).downloadDataObject(
                eq("/external/data/file.txt"),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                isNull(),
                eq("test-user"),
                isNull(),
                eq(true),
                isNull(),
                eq(123L),
                eq(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED),
                any(),
                eq(true));
    }

    @Test
    void testDownloadExternal_FailureCleansUpTemporaryArchiveLink() throws Exception {
        HpcDownloadRequestDTO request = new HpcDownloadRequestDTO();
        setPrivateField("downloadArchiveLinkBasePath", "/tmp/archive");
        stubSystemAccountCallback();

        HpcDataTransferConfiguration s3Config = buildExternalArchiveConfiguration(
                "s3-config-2", "dm-config-2", "/external", "bucket-2", "archive-object2");
        HpcDataManagementConfiguration dmConfig = buildDataManagementConfiguration("/irods-root");
        dmConfig.setId("dm-config-2");

        when(dataManagementService.getS3ArchiveConfigurationForExternalPath("/external/file.txt")).thenReturn(s3Config);
        when(dataManagementService.getDataManagementConfiguration("dm-config-2")).thenReturn(dmConfig);
        when(dataManagementService.getDataObject("/irods-root/file.txt")).thenReturn(null);
        var tempLink = mock(gov.nih.nci.hpc.domain.datamanagement.HpcDataObject.class);
        when(dataManagementService.getDataObject("/tmp/archive/external/file.txt")).thenReturn(null, tempLink);

        var user = mock(gov.nih.nci.hpc.domain.model.HpcUser.class);
        var account = mock(gov.nih.nci.hpc.domain.user.HpcNciAccount.class);
        when(account.getFirstName()).thenReturn("Test");
        when(account.getLastName()).thenReturn("User");
        when(user.getNciAccount()).thenReturn(account);
        when(securityService.getUser("test-user")).thenReturn(user);

        HpcDataObjectRegistrationResponseDTO registrationResponse = new HpcDataObjectRegistrationResponseDTO();
        registrationResponse.setRegistered(true);
        doReturn(registrationResponse).when(service).registerDataObject(
                eq("/tmp/archive/external/file.txt"),
                any(HpcDataObjectRegistrationRequestDTO.class),
                isNull(),
                eq("test-user"),
                eq("Test User"),
                eq("dm-config-2"),
                eq(true));

        HpcSystemGeneratedMetadata metadata = new HpcSystemGeneratedMetadata();
        metadata.setDataTransferType(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType.S_3);
        metadata.setArchiveLocation(new gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation());
        metadata.setConfigurationId("dm-config-2");
        metadata.setS3ArchiveConfigurationId("s3-config-2");
        metadata.setSourceSize(55L);
        metadata.setDataTransferStatus(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED);
        when(metadataService.getDataObjectSystemGeneratedMetadata("/tmp/archive/external/file.txt")).thenReturn(metadata);

        when(dataTransferService.downloadDataObject(
                eq("/external/file.txt"),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                isNull(),
                eq("test-user"),
                isNull(),
                eq(true),
                isNull(),
                eq(55L),
                eq(gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus.ARCHIVED),
                any(),
                eq(true))).thenThrow(new HpcException("download failed", HpcErrorType.UNEXPECTED_ERROR));

        HpcMetadataEntries metadataEntries = new HpcMetadataEntries();
        metadataEntries.getSelfMetadataEntries().clear();
        when(metadataService.getDataObjectMetadataEntries("/tmp/archive/external/file.txt", false)).thenReturn(metadataEntries);
        when(metadataService.toSystemGeneratedMetadata(metadataEntries.getSelfMetadataEntries())).thenReturn(metadata);
        when(dataTransferService.deleteTemporaryArchiveLink("/tmp/archive/external/file.txt", "dm-config-2", "s3-config-2")).thenReturn(true);

        HpcException exception = assertThrows(HpcException.class,
                () -> invokeDownloadExternal("/external/file.txt", request));

        assertTrue(exception.getMessage().contains("Failed the Registration/Download step for external download: download failed"));
        verify(dataTransferService).deleteTemporaryArchiveLink("/tmp/archive/external/file.txt", "dm-config-2", "s3-config-2");
    }

        @Test
        void testDownloadCollectionFromExternalSource_NullRequest() {
        HpcException exception = assertThrows(HpcException.class,
            () -> service.downloadCollectionFromExternalSource("/external/path", null));

        assertEquals("Null download request", exception.getMessage());
        verifyNoInteractions(dataManagementService, dataTransferService);
        }

        @Test
        void testDownloadCollectionFromExternalSource_MissingArchiveLinkBasePath() throws Exception {
        setPrivateField("downloadArchiveLinkBasePath", null);

        HpcException exception = assertThrows(HpcException.class,
            () -> service.downloadCollectionFromExternalSource("/external/path", new HpcDownloadRequestDTO()));

        assertEquals("Download archive link base path is not configured as property: hpc.bus.downloadArchiveLinkBasePath",
            exception.getMessage());
        verifyNoInteractions(dataManagementService, dataTransferService);
        }

        @Test
        void testDownloadCollectionFromExternalSource_NoMatchingS3Configuration() throws Exception {
        when(dataManagementService.getS3ArchiveConfigurationForExternalPath("/external/path")).thenReturn(null);

        HpcException exception = assertThrows(HpcException.class,
            () -> service.downloadCollectionFromExternalSource("/external/path", new HpcDownloadRequestDTO()));

        assertEquals("Invalid S3 configuration for external download for path: /external/path. "
            + "No matching S3 archive configuration found for external download path: /external/path",
            exception.getMessage());
        verify(dataManagementService).getS3ArchiveConfigurationForExternalPath("/external/path");
        verifyNoInteractions(dataTransferService);
        }

        @Test
        void testDownloadCollectionFromExternalSource_RejectsBothAppendIndicators() throws Exception {
        HpcDownloadRequestDTO request = new HpcDownloadRequestDTO();
        request.setAppendPathToDownloadDestination(true);
        request.setAppendCollectionNameToDownloadDestination(true);
        HpcDataTransferConfiguration s3Config = new HpcDataTransferConfiguration();
        stubExistingExternalDirectory();

        when(dataManagementService.getS3ArchiveConfigurationForExternalPath("/external/path")).thenReturn(s3Config);

        HpcException exception = assertThrows(HpcException.class,
            () -> service.downloadCollectionFromExternalSource("/external/path", request));

        assertEquals("Both append indicators are set: /external/path", exception.getMessage());
        verify(dataTransferService).getPathAttributes(any(HpcFileLocation.class));
        verifyNoMoreInteractions(dataTransferService);
        verify(dataManagementService).getS3ArchiveConfigurationForExternalPath("/external/path");
        }

        @Test
        void testDownloadCollectionFromExternalSource_DefaultsAppendIndicatorsAndReturnsTaskReceipt() throws Exception {
        stubExistingExternalDirectory();
        stubDirectoryListing("External", "/external/path", null, "dm-config-1", null,
            directoryEntry("/external/path/subdirectory", true), directoryEntry("/external/path/file.txt", false));
        HpcDownloadRequestDTO request = new HpcDownloadRequestDTO();
        HpcDataTransferConfiguration s3Config = new HpcDataTransferConfiguration();
        s3Config.setDataManagementConfigurationId("dm-config-1");
        HpcDataManagementConfiguration dmConfig = buildDataManagementConfiguration("/irods-root");
        dmConfig.setId("dm-config-1");

        HpcCollectionDownloadTask task = new HpcCollectionDownloadTask();
        task.setId("collection-task-1");
        gov.nih.nci.hpc.domain.datatransfer.HpcS3DownloadDestination destination =
            new gov.nih.nci.hpc.domain.datatransfer.HpcS3DownloadDestination();
        HpcFileLocation destinationLocation = new HpcFileLocation();
        destinationLocation.setFileContainerId("download-bucket");
        destinationLocation.setFileId("downloads/task-1");
        destination.setDestinationLocation(destinationLocation);
        task.setS3DownloadDestination(destination);

        when(dataManagementService.getS3ArchiveConfigurationForExternalPath("/external/path")).thenReturn(s3Config);
        when(dataManagementService.getDataManagementConfiguration("dm-config-1")).thenReturn(dmConfig);
        stubArchiveCollectionReadPermission("/irods-root");
        when(dataTransferService.downloadCollection(eq("/external/path"), isNull(), isNull(), isNull(), isNull(),
            isNull(), isNull(), eq("test-user"), eq("dm-config-1"), eq(false), eq(false), eq(true)))
            .thenReturn(task);

        HpcCollectionDownloadResponseDTO response = service.downloadCollectionFromExternalSource("/external/path",
            request);

        assertEquals("collection-task-1", response.getTaskId());
        assertEquals(destinationLocation, response.getDestinationLocation());
        assertEquals(false, request.getAppendPathToDownloadDestination());
        assertEquals(false, request.getAppendCollectionNameToDownloadDestination());
        verify(dataTransferService).listDirectory(any(HpcFileLocation.class), isNull(), eq("dm-config-1"), isNull());
        verify(dataTransferService).downloadCollection(eq("/external/path"), isNull(), isNull(), isNull(), isNull(),
        isNull(), isNull(), eq("test-user"), eq("dm-config-1"), eq(false), eq(false), eq(true));
        }

        @Test
        void testDownloadCollectionFromExternalSource_WrapsDownloadTaskFailure() throws Exception {
        stubExistingExternalDirectory();
        stubDirectoryListing("External", "/external/path", null, "dm-config-2", null,
            directoryEntry("/external/path/file.txt", false));
        HpcDownloadRequestDTO request = new HpcDownloadRequestDTO();
        request.setAppendPathToDownloadDestination(true);
        HpcDataTransferConfiguration s3Config = new HpcDataTransferConfiguration();
        s3Config.setDataManagementConfigurationId("dm-config-2");
        HpcDataManagementConfiguration dmConfig = buildDataManagementConfiguration("/irods-root");
        dmConfig.setId("dm-config-2");

        when(dataManagementService.getS3ArchiveConfigurationForExternalPath("/external/path")).thenReturn(s3Config);
        when(dataManagementService.getDataManagementConfiguration("dm-config-2")).thenReturn(dmConfig);
        stubArchiveCollectionReadPermission("/irods-root");
        when(dataTransferService.downloadCollection(eq("/external/path"), isNull(), isNull(), isNull(), isNull(),
            isNull(), isNull(), eq("test-user"), eq("dm-config-2"), eq(true), eq(false), eq(true)))
            .thenThrow(new HpcException("transfer unavailable", HpcErrorType.UNEXPECTED_ERROR));

        HpcException exception = assertThrows(HpcException.class,
            () -> service.downloadCollectionFromExternalSource("/external/path", request));

        assertEquals("Failed to create download task for external download for path: /external/path. transfer unavailable",
            exception.getMessage());
        }

    @Test
    void testDownloadCollectionFromExternalSource_RejectsCollectionWithOnlyDirectories() throws HpcException {
        String path = "/external/path";
        stubExistingExternalDirectory();
        HpcDataTransferConfiguration s3Config = new HpcDataTransferConfiguration();
        s3Config.setDataManagementConfigurationId("dm-config");
        when(dataManagementService.getS3ArchiveConfigurationForExternalPath(path))
                .thenReturn(s3Config);
        stubExternalPathArchiveAccess();
        String nestedPath = path + "/empty";
        stubDirectoryListing("External", path, null, "dm-config", null, directoryEntry(nestedPath, true));
        stubDirectoryListing("External", nestedPath, null, "dm-config", null);

        HpcException exception = assertThrows(HpcException.class,
                () -> service.downloadCollectionFromExternalSource(path, new HpcDownloadRequestDTO()));

        assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, exception.getErrorType());
        assertEquals("Collection path " + path + " contains no objects.", exception.getMessage());
        verify(dataTransferService, times(2)).getPathAttributes(any(HpcFileLocation.class));
        verify(dataTransferService, times(2)).listDirectory(any(HpcFileLocation.class), isNull(),
                eq("dm-config"), isNull());
        verifyNoMoreInteractions(dataTransferService);
    }

    @Test
    void testDownloadExternalCollections_FindsNestedS3FileAndSkipsRemainingDirectories() throws HpcException {
        String path = "/external/path";
        var s3Config = buildExternalArchiveConfiguration("s3-config", "dm-config", "/external", "bucket-a", "prefix");
        s3Config.setUseS3Listing(true);
        when(dataManagementService.getS3ArchiveConfigurationForExternalPath(path)).thenReturn(s3Config);
        stubExternalPathArchiveAccess();

        var attributes = new HpcPathAttributes();
        attributes.setExists(true);
        attributes.setIsDirectory(true);
        when(dataTransferService.getPathAttributes(eq(HpcDataTransferType.S_3), any(HpcFileLocation.class),
                anyBoolean(), eq("dm-config"), eq("s3-config"))).thenReturn(attributes);

        String prefix = "prefix/path";
        stubDirectoryListing("bucket-a", prefix, HpcDataTransferType.S_3, "dm-config", "s3-config",
                directoryEntry(prefix + "/empty", true), directoryEntry(prefix + "/nested", true),
                directoryEntry(prefix + "/unvisited", true));
        stubDirectoryListing("bucket-a", prefix + "/empty", HpcDataTransferType.S_3, "dm-config", "s3-config");
        stubDirectoryListing("bucket-a", prefix + "/nested", HpcDataTransferType.S_3, "dm-config", "s3-config",
                directoryEntry(prefix + "/nested/file.txt", false));

        var task = new HpcCollectionDownloadTask();
        task.setId("collection-task-1");
        when(dataTransferService.downloadCollections(List.of(path), null, null, null, null, null, null,
                "test-user", "dm-config", true, false, true)).thenReturn(task);

        var request = new HpcBulkDataObjectDownloadRequestDTO();
        request.getCollectionPaths().add(path);
        var response = service.downloadDataObjectsOrCollectionsFromExternalSource(request);

        assertEquals("collection-task-1", response.getTaskId());
        verify(dataTransferService, times(3)).listDirectory(any(HpcFileLocation.class), eq(HpcDataTransferType.S_3),
                eq("dm-config"), eq("s3-config"));
    }

    @Test
    void testGetFilesFromExternalSource_CollectionBuildsDryRunRequestAndRemapsFilePaths() throws Exception {
        HpcCollectionDownloadTask downloadTask = createCollectionDownloadTask(
                HpcDownloadTaskType.COLLECTION, "/external/data", Collections.emptyList());
        HpcDataTransferConfiguration s3Configuration = buildExternalArchiveConfiguration(
                "s3-config-1", "dm-config-1", "/external", "bucket-1", "archive-object");
        HpcDataManagementConfiguration dataManagementConfiguration = buildDataManagementConfiguration("/irods-root");
        when(dataManagementService.getS3ArchiveConfigurationForExternalPath("/external/data"))
                .thenReturn(s3Configuration);
        when(dataManagementService.getDataManagementConfiguration("dm-config-1"))
                .thenReturn(dataManagementConfiguration);
        HpcBulkDataObjectRegistrationResponseDTO expectedResponse =
                buildScannedRegistrationResponse("archive-object/data/file.txt");
        doReturn(expectedResponse).when(service).registerDataObjects(any(), eq("download-user"));

        HpcBulkDataObjectRegistrationResponseDTO response = service.getCollectionFilesFromExternalSource(downloadTask.getPath(),downloadTask.getUserId());

        assertEquals(expectedResponse, response);
        verify(response.getDataObjectRegistrationItems().get(0)).setPath("/external/data/file.txt");
        var registrationRequestCaptor = org.mockito.ArgumentCaptor
                .forClass(HpcBulkDataObjectRegistrationRequestDTO.class);
        verify(service).registerDataObjects(registrationRequestCaptor.capture(), eq("download-user"));
        HpcBulkDataObjectRegistrationRequestDTO registrationRequest = registrationRequestCaptor.getValue();
        assertEquals(true, registrationRequest.getDryRun());
        assertEquals(1, registrationRequest.getDirectoryScanRegistrationItems().size());
        var directoryScan = registrationRequest.getDirectoryScanRegistrationItems().get(0);
        assertEquals("archive-object/data",
                directoryScan.getS3ArchiveScanDirectory().getDirectoryLocation().getFileId());
        assertEquals("bucket-1",
                directoryScan.getS3ArchiveScanDirectory().getDirectoryLocation().getFileContainerId());
        assertEquals("/irods-root", directoryScan.getBasePath());
        assertEquals("s3-config-1", directoryScan.getS3ArchiveConfigurationId());
    }

    private HpcCollectionDownloadTask createCollectionDownloadTask(
            HpcDownloadTaskType type, String path, java.util.List<String> collectionPaths) {
        HpcCollectionDownloadTask downloadTask = new HpcCollectionDownloadTask();
        downloadTask.setId("download-task-1");
        downloadTask.setType(type);
        downloadTask.setPath(path);
        downloadTask.setUserId("download-user");
        downloadTask.getCollectionPaths().addAll(collectionPaths);
        return downloadTask;
    }

    private HpcBulkDataObjectRegistrationResponseDTO buildScannedRegistrationResponse(String... s3FilePaths) {
        HpcBulkDataObjectRegistrationResponseDTO response = new HpcBulkDataObjectRegistrationResponseDTO();
        for (String s3FilePath : s3FilePaths) {
            HpcDataObjectRegistrationItemDTO item = mock(HpcDataObjectRegistrationItemDTO.class, RETURNS_DEEP_STUBS);
            when(item.getArchiveLinkSource().getSourceLocation().getFileId()).thenReturn(s3FilePath);
            response.getDataObjectRegistrationItems().add(item);
        }
        return response;
    }

    @Test
    void testListObjects_UsesS3PrefixAndRemapsExternalPath() throws Exception {
        String externalPath = "/external/project";
        HpcDataTransferConfiguration configuration = buildExternalDownloadConfiguration("dm-config", "s3-config",
                "/external", "/base", "bucket-a", "archive-object-");
        configuration.setUseS3Listing(true);
        when(dataManagementService.getS3ArchiveConfigurationForExternalPath(externalPath)).thenReturn(configuration);
        stubExternalPathArchiveAccess();

        var pathAttributes = mock(HpcPathAttributes.class);
        when(pathAttributes.getExists()).thenReturn(true);
        when(pathAttributes.getIsDirectory()).thenReturn(true);
        when(dataTransferService.getPathAttributes(eq(HpcDataTransferType.S_3), any(HpcFileLocation.class),
                anyBoolean(), eq("dm-config"), eq("s3-config"))).thenReturn(pathAttributes);

        var listedFile = new HpcListObjectsEntry();
        listedFile.setName("file.txt");
        listedFile.setPath("archive-object-/project/file.txt");
        var directoryListing = Collections.singletonList(listedFile);
        when(dataTransferService.listDirectory(any(HpcFileLocation.class), eq(HpcDataTransferType.S_3),
                eq("dm-config"), eq("s3-config"))).thenReturn(directoryListing);

        var response = service.listObjects(externalPath);

        assertEquals("/external/project/file.txt", response.getContents().get(0).getPath());
        assertEquals("file.txt", response.getContents().get(0).getName());
        assertEquals(1, response.getTotalRecords());
        verify(dataTransferService).listDirectory(argThat(location ->
                "bucket-a".equals(location.getFileContainerId())
                        && "archive-object-/project".equals(location.getFileId())),
                eq(HpcDataTransferType.S_3), eq("dm-config"), eq("s3-config"));
    }

    @Test
    void testCalculateTotalSize_RecursesThroughS3Directories() throws Exception {
        String externalPath = "/external/project";
        HpcDataTransferConfiguration configuration = buildExternalDownloadConfiguration("dm-config", "s3-config",
                "/external", "/base", "bucket-a", "archive-object-");
        configuration.setUseS3Listing(true);
        when(dataManagementService.getS3ArchiveConfigurationForExternalPath(externalPath)).thenReturn(configuration);
        stubExternalPathArchiveAccess();
        when(dataManagementService.collectionExists("/base/project")).thenReturn(false);

        var pathAttributes = mock(HpcPathAttributes.class);
        when(pathAttributes.getExists()).thenReturn(true);
        when(pathAttributes.getIsDirectory()).thenReturn(true);
        when(dataTransferService.getPathAttributes(eq(HpcDataTransferType.S_3), any(HpcFileLocation.class),
                anyBoolean(), eq("dm-config"), eq("s3-config"))).thenReturn(pathAttributes);

        var subdirectory = mock(HpcListObjectsEntry.class);
        when(subdirectory.getIsDirectory()).thenReturn(true);
        when(subdirectory.getPath()).thenReturn("archive-object-/project/nested");
        var file = mock(HpcListObjectsEntry.class);
        when(file.getIsDirectory()).thenReturn(false);
        when(file.getSize()).thenReturn(17L);
        when(dataTransferService.listDirectory(any(HpcFileLocation.class), eq(HpcDataTransferType.S_3),
                eq("dm-config"), eq("s3-config")))
                .thenAnswer(invocation -> {
                    var location = invocation.<HpcFileLocation>getArgument(0);
                    return "archive-object-/project".equals(location.getFileId())
                            ? Collections.singletonList(subdirectory) : Collections.singletonList(file);
                });

        var request = new HpcCalculateTotalSizeRequestDTO();
        request.getPaths().add(externalPath);
        request.setIncludeArchived(false);
        var response = service.calculateTotalSize(request);

        assertEquals(1, response.getCalculateTotalSizeResponse().size());
        assertEquals(1L, response.getCalculateTotalSizeResponse().get(0).getObjectCount());
        assertEquals(17L, response.getCalculateTotalSizeResponse().get(0).getSize());
        verify(dataTransferService).listDirectory(argThat(location ->
                "bucket-a".equals(location.getFileContainerId())
                        && "archive-object-/project".equals(location.getFileId())),
                eq(HpcDataTransferType.S_3), eq("dm-config"), eq("s3-config"));
        verify(dataTransferService).listDirectory(argThat(location ->
                "bucket-a".equals(location.getFileContainerId())
                        && "archive-object-/project/nested".equals(location.getFileId())),
                eq(HpcDataTransferType.S_3), eq("dm-config"), eq("s3-config"));
    }

    @Test
    void testListObjectsAndCalculateTotalSize_FallBackToPosixListing() throws Exception {
        String externalPath = "/external/project";
        HpcDataTransferConfiguration configuration = buildExternalDownloadConfiguration("dm-config", "s3-config",
                "/external", "/base", "bucket-a", "archive-object-");
        configuration.setUseS3Listing(false);
        when(dataManagementService.getS3ArchiveConfigurationForExternalPath(externalPath)).thenReturn(configuration);
        stubExternalPathArchiveAccess();
        when(dataManagementService.collectionExists("/base/project")).thenReturn(false);

        var pathAttributes = mock(HpcPathAttributes.class);
        when(pathAttributes.getExists()).thenReturn(true);
        when(pathAttributes.getIsDirectory()).thenReturn(true);
        when(dataTransferService.getPathAttributes(any(HpcFileLocation.class))).thenReturn(pathAttributes);
        var listedFile = new HpcListObjectsEntry();
        listedFile.setName("file.txt");
        listedFile.setPath(externalPath + "/file.txt");
        listedFile.setSize(8L);
        var directoryListing = Collections.singletonList(listedFile);
        when(dataTransferService.listDirectory(any(HpcFileLocation.class), isNull(), eq("dm-config"),
                eq("s3-config"))).thenReturn(directoryListing);

        var request = new HpcCalculateTotalSizeRequestDTO();
        request.getPaths().add(externalPath);
        request.setIncludeArchived(false);
        var response = service.calculateTotalSize(request);

        assertEquals(1, response.getCalculateTotalSizeResponse().size());
        assertEquals(1L, response.getCalculateTotalSizeResponse().get(0).getObjectCount());
        assertEquals(8L, response.getCalculateTotalSizeResponse().get(0).getSize());
        var listingResponse = service.listObjects(externalPath);
        assertEquals(externalPath + "/file.txt", listingResponse.getContents().get(0).getPath());
        verify(dataTransferService, times(2)).listDirectory(argThat(location ->
                "External".equals(location.getFileContainerId()) && externalPath.equals(location.getFileId())),
                isNull(), eq("dm-config"), eq("s3-config"));
    }

    private void stubExistingExternalDirectory() throws HpcException {
        var attributes = new HpcPathAttributes();
        attributes.setExists(true);
        attributes.setIsDirectory(true);
        var permissions = new HpcPathPermissions();
        permissions.setOwner("test-user");
        attributes.setPermissions(permissions);
        when(dataTransferService.getPathAttributes(any(HpcFileLocation.class))).thenReturn(attributes);
    }

    private HpcListObjectsEntry directoryEntry(String path, boolean isDirectory) {
        var entry = new HpcListObjectsEntry();
        entry.setPath(path);
        entry.setIsDirectory(isDirectory);
        return entry;
    }

    private void stubDirectoryListing(String containerId, String fileId, HpcDataTransferType transferType,
            String configurationId, String s3ConfigurationId, HpcListObjectsEntry... entries) throws HpcException {
        when(dataTransferService.listDirectory(argThat(location -> location != null
                && containerId.equals(location.getFileContainerId()) && fileId.equals(location.getFileId())),
                eq(transferType), eq(configurationId), eq(s3ConfigurationId))).thenReturn(List.of(entries));
    }

    private void stubExternalPathArchiveAccess() throws HpcException {
        when(securityService.getRequestInvoker().getUserRole()).thenReturn(HpcUserRole.SYSTEM_ADMIN);
        when(dataManagementService.getDataManagementConfiguration("dm-config"))
                .thenReturn(buildDataManagementConfiguration("/base"));
        stubArchiveCollectionReadPermission("/base");
    }

    private void stubArchiveCollectionReadPermission(String basePath) throws HpcException {
        var permission = mock(HpcSubjectPermission.class);
        when(permission.getPermission()).thenReturn(HpcPermission.READ);
        when(dataManagementService.getCollectionPermission(basePath)).thenReturn(permission);
    }

    private void stubSystemAccountCallback() throws HpcException {
        doAnswer(invocation -> {
            HpcSystemAccountFunctionNoReturn callback = invocation.getArgument(1);
            callback.execute();
            return null;
        }).when(securityService).executeAsSystemAccount(any(), any(HpcSystemAccountFunctionNoReturn.class));
    }

    private HpcDataObjectDownloadResponseDTO invokeDownloadExternal(String path, HpcDownloadRequestDTO request) throws Exception {
        Method method = HpcDataManagementBusServiceImpl.class.getDeclaredMethod(
                "downloadExternal", String.class, HpcDownloadRequestDTO.class, String.class, String.class,
                String.class, boolean.class, String.class);
        method.setAccessible(true);
        try {
            return (HpcDataObjectDownloadResponseDTO) method.invoke(service, path, request, null, "test-user", null, true, null);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HpcException) {
                throw (HpcException) cause;
            }
            throw e;
        }
    }

    private HpcDataTransferConfiguration buildExternalArchiveConfiguration(
            String id, String dataManagementConfigurationId, String posixPath, String bucket, String archiveObjectId) {
        HpcDataTransferConfiguration config = new HpcDataTransferConfiguration();
        config.setId(id);
        config.setDataManagementConfigurationId(dataManagementConfigurationId);
        config.setPosixPath(posixPath);

        gov.nih.nci.hpc.domain.datatransfer.HpcArchive archive = new gov.nih.nci.hpc.domain.datatransfer.HpcArchive();
        gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation fileLocation = new gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation();
        fileLocation.setFileContainerId(bucket);
        fileLocation.setFileId(archiveObjectId);
        archive.setFileLocation(fileLocation);
        config.setBaseArchiveDestination(archive);
        return config;
    }

        private HpcDataTransferConfiguration buildExternalDownloadConfiguration(String configurationId,
            String s3ArchiveConfigurationId, String posixPath, String basePath, String bucket, String archiveObjectId) {
        var baseArchiveDestination = mock(gov.nih.nci.hpc.domain.datatransfer.HpcArchive.class);
        var fileLocation = new gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation();
        fileLocation.setFileContainerId(bucket);
        fileLocation.setFileId(archiveObjectId);
        when(baseArchiveDestination.getFileLocation()).thenReturn(fileLocation);

        var s3ArchiveConfiguration = new HpcDataTransferConfiguration();
        s3ArchiveConfiguration.setId(s3ArchiveConfigurationId);
        s3ArchiveConfiguration.setDataManagementConfigurationId(configurationId);
        s3ArchiveConfiguration.setPosixPath(posixPath);
        s3ArchiveConfiguration.setBaseArchiveDestination(baseArchiveDestination);
        return s3ArchiveConfiguration;
    }

    private HpcDataManagementConfiguration buildDataManagementConfiguration(String basePath) {
        var configuration = new HpcDataManagementConfiguration();
        configuration.setBasePath(basePath);
        return configuration;
    }

    private void setPrivateField(String fieldName, Object value) {
        try {
            Field field = HpcDataManagementBusServiceImpl.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(service, value);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Failed to set field: " + fieldName, e);
        }
    }

}