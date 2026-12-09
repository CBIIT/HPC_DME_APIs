/**
 * HpcSystemBusServiceImpl.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.bus.impl;

import static gov.nih.nci.hpc.util.HpcUtil.toIntExact;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.CollectionUtils;

import gov.nih.nci.hpc.bus.HpcDataManagementBusService;
import gov.nih.nci.hpc.bus.HpcSystemBusService;
import gov.nih.nci.hpc.bus.aspect.HpcExecuteAsSystemAccount;
import gov.nih.nci.hpc.domain.datamanagement.HpcBulkDataObjectRegistrationTaskStatus;
import gov.nih.nci.hpc.domain.datamanagement.HpcCollection;
import gov.nih.nci.hpc.domain.datamanagement.HpcCollectionListingEntry;
import gov.nih.nci.hpc.domain.datamanagement.HpcDataObject;
import gov.nih.nci.hpc.domain.datamanagement.HpcDataObjectRegistrationTaskItem;
import gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes;
import gov.nih.nci.hpc.domain.datatransfer.HpcArchiveObjectMetadata;
import gov.nih.nci.hpc.domain.datatransfer.HpcAsperaDownloadDestination;
import gov.nih.nci.hpc.domain.datatransfer.HpcBoxDownloadDestination;
import gov.nih.nci.hpc.domain.datatransfer.HpcCollectionDownloadTask;
import gov.nih.nci.hpc.domain.datatransfer.HpcCollectionDownloadTaskItem;
import gov.nih.nci.hpc.domain.datatransfer.HpcCollectionDownloadTaskStatus;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataObjectDownloadTask;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferDownloadReport;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferDownloadStatus;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadMethod;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadReport;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferUploadStatus;
import gov.nih.nci.hpc.domain.datatransfer.HpcDeepArchiveStatus;
import gov.nih.nci.hpc.domain.datatransfer.HpcDownloadResult;
import gov.nih.nci.hpc.domain.datatransfer.HpcDownloadTaskResult;
import gov.nih.nci.hpc.domain.datatransfer.HpcDownloadTaskStatus;
import gov.nih.nci.hpc.domain.datatransfer.HpcDownloadTaskType;
import gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation;
import gov.nih.nci.hpc.domain.datatransfer.HpcGlobusDownloadDestination;
import gov.nih.nci.hpc.domain.datatransfer.HpcGoogleDownloadDestination;
import gov.nih.nci.hpc.domain.datatransfer.HpcS3DownloadDestination;
import gov.nih.nci.hpc.domain.datatransfer.HpcStreamingUploadSource;
import gov.nih.nci.hpc.domain.datatransfer.HpcUploadSource;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.metadata.HpcCompoundMetadataQuery;
import gov.nih.nci.hpc.domain.metadata.HpcCompoundMetadataQueryOperator;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataQuery;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataQueryOperator;
import gov.nih.nci.hpc.domain.model.HpcBulkDataObjectRegistrationItem;
import gov.nih.nci.hpc.domain.model.HpcBulkDataObjectRegistrationTask;
import gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration;
import gov.nih.nci.hpc.domain.model.HpcDataObjectRegistrationRequest;
import gov.nih.nci.hpc.domain.model.HpcDataObjectUploadResponse;
import gov.nih.nci.hpc.domain.model.HpcSystemGeneratedMetadata;
import gov.nih.nci.hpc.domain.model.HpcUser;
import gov.nih.nci.hpc.domain.notification.HpcEvent;
import gov.nih.nci.hpc.domain.notification.HpcEventType;
import gov.nih.nci.hpc.domain.notification.HpcNotificationDeliveryMethod;
import gov.nih.nci.hpc.domain.notification.HpcNotificationSubscription;
import gov.nih.nci.hpc.domain.report.HpcReportCriteria;
import gov.nih.nci.hpc.domain.report.HpcReportType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcUserRole;
import gov.nih.nci.hpc.dto.datamanagement.HpcCollectionDownloadStatusDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataObjectDownloadResponseDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcDataObjectRegistrationItemDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcDataObjectRegistrationRequestDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcDownloadRequestDTO;
import gov.nih.nci.hpc.dto.datamanagement.v2.HpcBulkDataObjectRegistrationResponseDTO;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.service.HpcDataManagementSecurityService;
import gov.nih.nci.hpc.service.HpcDataManagementService;
import gov.nih.nci.hpc.service.HpcDataSearchService;
import gov.nih.nci.hpc.service.HpcDataTieringService;
import gov.nih.nci.hpc.service.HpcDataTransferService;
import gov.nih.nci.hpc.service.HpcEventService;
import gov.nih.nci.hpc.service.HpcMetadataService;
import gov.nih.nci.hpc.service.HpcNotificationService;
import gov.nih.nci.hpc.service.HpcReportService;
import gov.nih.nci.hpc.service.HpcSecurityService;

/**
 * HPC System Business Service Implementation.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcSystemBusServiceImpl implements HpcSystemBusService {
	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// Security Application Service Instance.
	@Autowired
	private HpcSecurityService securityService = null;

	// Data Transfer Application Service Instance.
	@Autowired
	private HpcDataTransferService dataTransferService = null;

	// Data Management Application Service Instance.
	@Autowired
	private HpcDataManagementService dataManagementService = null;

	// Data Management Bus Service Instance.
	@Autowired
	private HpcDataManagementBusService dataManagementBusService = null;

	// The data management (iRODS) security service.
	@Autowired
	private HpcDataManagementSecurityService dataManagementSecurityService = null;

	// Notification Application Service Instance.
	@Autowired
	private HpcNotificationService notificationService = null;

	// Event Application Service Instance.
	@Autowired
	private HpcEventService eventService = null;

	// Metadata Application Service Instance
	@Autowired
	private HpcMetadataService metadataService = null;

	// Reports Application Service Instance
	@Autowired
	private HpcReportService reportService = null;

	// Data Tiering Application Service Instance
	@Autowired
	private HpcDataTieringService dataTieringService = null;

	// Data Search Application Service instance.
	@Autowired
	private HpcDataSearchService dataSearchService = null;

	// The collection download task executor.
	@Autowired
	@Qualifier("hpcCollectionDownloadTaskExecutor")
	Executor collectionDownloadTaskExecutor = null;

	// The collection download task executor.
	@Autowired
	@Qualifier("hpcDataObjectDownloadTaskExecutor")
	Executor dataObjectDownloadTaskExecutor = null;

	// The data-object upload from file-system task executor.
	@Autowired
	@Qualifier("hpcDataObjectFileSystemUploadTaskExecutor")
	Executor dataObjectFileSystemUploadTaskExecutor = null;

	// Max download tasks that can be in-process for a user
	@Value("${hpc.bus.maxPermittedInProcessDownloadTasksPerUser}")
	private int maxPermittedInProcessDownloadTasksPerUser = 0;

	// Max number of files in pre-signed url upload to process in one run of the
	// scheduled task. This is a temp solution
	@Value("${hpc.bus.maxDataTranferUploadInProgressWithGeneratedUrlToProcess}")
	private int maxDataTranferUploadInProgressWithGeneratedUrlToProcess = 0;

	// A configured ID representing the server performing a scheduled task.
	@Value("${hpc.service.serverId}")
	private String serverId = null;

	// Indicator whether this server performs the 'processCollectionDownloadTasks'
	// task. Note that just one server is expected to perform this task
	@Value("${hpc.bus.processCollectionDownloadTasksPerformer}")
	private Boolean processCollectionDownloadTasksPerformer;

	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Constructor for Spring Dependency Injection. */
	private HpcSystemBusServiceImpl() {
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	// ---------------------------------------------------------------------//
	// HpcSystemBusService Interface Implementation
	// ---------------------------------------------------------------------//

	@Override
	@HpcExecuteAsSystemAccount
	public void processDataTranferUploadReceived() throws HpcException {
		// Iterate through the data objects that their data transfer is in-progress.
		List<HpcDataObject> dataObjectsReceived = dataManagementService.getDataObjectsUploadReceived();
		for (HpcDataObject dataObject : dataObjectsReceived) {
			String path = dataObject.getAbsolutePath();
			logger.info("Processing data object upload received: {}", path);
			try {
				// Get the system metadata.
				HpcSystemGeneratedMetadata systemGeneratedMetadata = metadataService
						.getDataObjectSystemGeneratedMetadata(path);

				// Transfer the data file.
				HpcDataObjectUploadResponse uploadResponse = dataTransferService.uploadDataObject(
						toGlobusUploadSource(systemGeneratedMetadata.getSourceLocation()), null, null, null, null, null,
						false, null, null, null, path, systemGeneratedMetadata.getObjectId(),
						systemGeneratedMetadata.getRegistrarId(), systemGeneratedMetadata.getCallerObjectId(),
						systemGeneratedMetadata.getConfigurationId(),
						systemGeneratedMetadata.getS3ArchiveConfigurationId());

				// Update system metadata of the data object.
				metadataService.updateDataObjectSystemGeneratedMetadata(path, uploadResponse.getArchiveLocation(),
						uploadResponse.getDataTransferRequestId(), null, uploadResponse.getDataTransferStatus(),
						uploadResponse.getDataTransferType(), null, uploadResponse.getDataTransferCompleted(), null,
						null, null, null, null, null);

			} catch (HpcException e) {
				logger.error("Failed to process queued data transfer upload :" + path, e);

				// Process the data object registration failure.
				processDataObjectRegistrationFailure(path, e.getMessage());
			}
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processDataTranferUploadInProgress() throws HpcException {
		// Iterate through the data objects that their data transfer is in-progress.
		List<HpcDataObject> dataObjectsInProgress = dataManagementService.getDataObjectsUploadInProgress();
		for (HpcDataObject dataObject : dataObjectsInProgress) {
			String path = dataObject.getAbsolutePath();

			logger.info("Processing data object upload in-progress: {}", path);
			try {
				// Get the system metadata.
				HpcSystemGeneratedMetadata systemGeneratedMetadata = metadataService
						.getDataObjectSystemGeneratedMetadata(path);

				// Get the data transfer upload request status.
				HpcDataTransferUploadReport dataTransferUploadReport = dataTransferService.getDataTransferUploadStatus(
						systemGeneratedMetadata.getDataTransferType(),
						systemGeneratedMetadata.getDataTransferRequestId(),
						systemGeneratedMetadata.getConfigurationId(),
						systemGeneratedMetadata.getS3ArchiveConfigurationId(), "upload data-object: " + path + " - ");

				HpcDataTransferUploadStatus dataTransferStatus = dataTransferUploadReport.getStatus();
				Calendar dataTransferCompleted = null;
				logger.debug("Data transfer upload report: {} - status: {}, {} bytes transferred", path, dataTransferStatus, dataTransferUploadReport.getBytesTransferred());
				switch (dataTransferStatus) {
				case ARCHIVED:
					// Data object is archived. Note: This is a configured filesystem archive.

					// Generate archive (File System) system generated metadata.
					HpcArchiveObjectMetadata objectMetadata = dataTransferService
							.addSystemGeneratedMetadataToDataObject(systemGeneratedMetadata.getArchiveLocation(),
									systemGeneratedMetadata.getDataTransferType(),
									systemGeneratedMetadata.getConfigurationId(),
									systemGeneratedMetadata.getS3ArchiveConfigurationId(),
									systemGeneratedMetadata.getObjectId(), systemGeneratedMetadata.getRegistrarId())
							.getArchiveObjectMetadata();

					// Update data management w/ data transfer status, checksum and completion time.
					dataTransferCompleted = Calendar.getInstance();
					Calendar deepArchiveDate = objectMetadata.getDeepArchiveStatus() != null
							&& objectMetadata.getDeepArchiveStatus().equals(HpcDeepArchiveStatus.IN_PROGRESS)
									? Calendar.getInstance()
									: null;
					metadataService.updateDataObjectSystemGeneratedMetadata(path, null, null,
							objectMetadata.getChecksum(), dataTransferStatus, null, null, dataTransferCompleted, null,
							null, null, objectMetadata.getDeepArchiveStatus(), deepArchiveDate, null);

					// Record data object registration result.
					systemGeneratedMetadata.setDataTransferCompleted(dataTransferCompleted);
					dataManagementService.addDataObjectRegistrationResult(path, systemGeneratedMetadata, true, null);

					break;

				case IN_TEMPORARY_ARCHIVE:
					// Data object is in temporary archive (This is a scratch space on DME server
					// used for 2-hop upload)
					// Globus completed transfer to the temporary archive. File will be uploaded to
					// S3 Archive next when
					// the processTemporaryArchive() scheduled task is called.

					// Update data transfer status.
					metadataService.updateDataObjectSystemGeneratedMetadata(path, null, null, null, dataTransferStatus,
							null, null, null, null, null, null, null, null, null);
					dataTransferService.updateDataObjectUploadProgress(systemGeneratedMetadata.getObjectId(), 0);

					// Remove from HPC_GLOBUS_TRANSFER_TASK
					dataTransferService.deleteGlobusTransferTask(systemGeneratedMetadata.getDataTransferRequestId());

					break;

				case FAILED:
					// Data transfer failed.

					// Remove from HPC_GLOBUS_TRANSFER_TASK
					if (systemGeneratedMetadata.getDataTransferType().equals(HpcDataTransferType.GLOBUS)
							&& !StringUtils.isEmpty(systemGeneratedMetadata.getDataTransferRequestId()))
						dataTransferService
								.deleteGlobusTransferTask(systemGeneratedMetadata.getDataTransferRequestId());

					throw new HpcException("Data transfer failed: " + dataTransferUploadReport.getMessage(),
							HpcErrorType.DATA_TRANSFER_ERROR);

				default:
					// Transfer is still in progress.
					logger.debug("Data transfer upload in progress: {} - {} bytes transferred, {}", path,
							dataTransferUploadReport.getBytesTransferred());
					dataTransferService.updateDataObjectUploadProgress(systemGeneratedMetadata.getObjectId(),
							dataTransferUploadReport.getBytesTransferred());
					continue;
				}

				// Data transfer upload completed (successfully or failed). Add an event if
				// needed.
				if (systemGeneratedMetadata.getRegistrationEventRequired()) {
					addDataTransferUploadEvent(systemGeneratedMetadata.getRegistrarId(), path, dataTransferStatus,
							systemGeneratedMetadata.getSourceLocation(), dataTransferCompleted,
							systemGeneratedMetadata.getDataTransferType(), systemGeneratedMetadata.getConfigurationId(),
							HpcDataTransferType.GLOBUS);
				}

			} catch (HpcException e) {
				logger.error("Failed to process data transfer upload in progress:" + path, e);

				// Process the data object registration failure.
				processDataObjectRegistrationFailure(path, e.getMessage());
			}
		}

	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processDataTranferUploadInProgressWithGeneratedURL() throws HpcException {
		// Iterate through the data objects that their data transfer is in-progress.
		List<HpcDataObject> dataObjectsInProgress = dataManagementService
				.getDataTranferUploadInProgressWithGeneratedURL();

		// This is a temporary solution (HPCDATAMGM-1696).
		// We sort the list of data objects in reversed order and pick the top
		// 'maxDataTranferUploadInProgressWithGeneratedUrlToProcess'
		logger.info("{} data object uploads via URL to process. Max allowed - {}", dataObjectsInProgress.size(),
				maxDataTranferUploadInProgressWithGeneratedUrlToProcess);
		dataObjectsInProgress.sort((HpcDataObject dataObject1, HpcDataObject dataObject2) -> dataObject1
				.getAbsolutePath().compareTo(dataObject2.getAbsolutePath()));
		Collections.reverse(dataObjectsInProgress);

		for (HpcDataObject dataObject : dataObjectsInProgress.subList(0,
				Math.min(dataObjectsInProgress.size(), maxDataTranferUploadInProgressWithGeneratedUrlToProcess))) {
			String path = dataObject.getAbsolutePath();
			logger.info("Processing data object uploaded via URL: {}", path);

			// Get the system metadata.
			HpcSystemGeneratedMetadata systemGeneratedMetadata = metadataService
					.getDataObjectSystemGeneratedMetadata(path);

			try {
				// Complete a single-part-upload. Note that multi-part and
				// single-part-with-completion, the user is making an API
				// call to complete the registration.
				boolean uploadCompleted = false;
				HpcDataTransferUploadMethod dataTransferMathod = systemGeneratedMetadata.getDataTransferMethod();
				if (HpcDataTransferUploadMethod.URL_SINGLE_PART.equals(dataTransferMathod)) {
					uploadCompleted = dataManagementBusService.completeS3Upload(path, systemGeneratedMetadata);

					if (!uploadCompleted) {
						logger.info(
								"Data object upload via URL still in progress or not started: {}. {}:{} not found in S3 archive config ID: {}",
								path, systemGeneratedMetadata.getArchiveLocation().getFileContainerId(),
								systemGeneratedMetadata.getArchiveLocation().getFileId(),
								systemGeneratedMetadata.getS3ArchiveConfigurationId());
					} else {
						logger.info("Data object upload via URL completed by the user: {}. DME Registration completed",
								path);
					}
				}

				if (!uploadCompleted && dataTransferService.uploadURLExpired(
						systemGeneratedMetadata.getDataTransferStarted(), systemGeneratedMetadata.getConfigurationId(),
						systemGeneratedMetadata.getS3ArchiveConfigurationId())) {
					// The data object was not found in archive. i.e. user did not complete the
					// upload and the upload URL has expired.
					logger.info("Upload URL expired [transfer-started: {}, config-id: {}, s3-config-id: {}] - {}",
							systemGeneratedMetadata.getDataTransferStarted(),
							systemGeneratedMetadata.getConfigurationId(),
							systemGeneratedMetadata.getS3ArchiveConfigurationId(), path);

					if (HpcDataTransferUploadMethod.URL_SINGLE_PART_WITH_COMPLETION.equals(dataTransferMathod)
							|| HpcDataTransferUploadMethod.URL_MULTI_PART.equals(dataTransferMathod)) {
						// Attempting to complete the upload for multi-part and
						// single-part-with-completion on behalf of the user (this should be done via
						// API call)
						uploadCompleted = dataManagementBusService.completeS3Upload(path, systemGeneratedMetadata);
						logger.info("URL expired for {} upload. Attempted to complete for the user result: {} - {}",
								dataTransferMathod, uploadCompleted, path);
						if (uploadCompleted) {
							continue;
						}
					}

					// Delete the data object.
					dataManagementService.delete(path, true);

					// Add event.
					addDataTransferUploadEvent(systemGeneratedMetadata.getRegistrarId(), path,
							HpcDataTransferUploadStatus.URL_GENERATED, null, null,
							systemGeneratedMetadata.getDataTransferType(), systemGeneratedMetadata.getConfigurationId(),
							HpcDataTransferType.S_3);

					// Record a registration result.
					dataManagementService.addDataObjectRegistrationResult(path, systemGeneratedMetadata, false,
							"Presigned upload URL expired");
				}

			} catch (HpcException e) {
				logger.error("Failed to process data transfer upload in progress with URL:" + path, e);

				// This exception prevented us from verifying whether the file was uploaded or
				// not by the
				// time the URL expired, so we cannot delete the metadata. This method will be
				// invoked
				// the next time around this task is executed, so if this exception was due to a
				// temp
				// reason such as S3 archive not being accessible, it should be resolved within
				// the next
				// or a subsequent round, and we should then be able to do proper processing
				// without
				// getting into this catch block.
				// deleteDataObject(path);

			}
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processDataTranferUploadStreamingInProgress(boolean streamingStopped) throws HpcException {
		// Iterate through the data objects that their data transfer is in-progress.
		List<HpcDataObject> dataObjectsInProgress = dataManagementService.getDataTranferUploadStreamingInProgress();
		for (HpcDataObject dataObject : dataObjectsInProgress) {
			String path = dataObject.getAbsolutePath();
			logger.info("Processing data object uploaded via Streaming [streaming-stopped = {}]: {}", streamingStopped,
					path);
			try {
				if (!streamingStopped) {
					// Get the system metadata.
					HpcSystemGeneratedMetadata systemGeneratedMetadata = metadataService
							.getDataObjectSystemGeneratedMetadata(path);

					// Check if the S3 upload completed, and update upload status accordingly.
					dataManagementBusService.completeS3Upload(path, systemGeneratedMetadata);
				} else {
					// Streaming stopped (server shutdown). We just update the status accordingly.
					logger.info("Upload streaming stopped for: {}", path);
					metadataService.updateDataObjectSystemGeneratedMetadata(path, null, null, null,
							HpcDataTransferUploadStatus.STREAMING_STOPPED, null, null, null, null, null, null, null,
							null, null);
				}

			} catch (HpcException e) {
				logger.error("Failed to process data transfer upload streaming in progress:" + path, e);

				// Process the data object registration failure.
				processDataObjectRegistrationFailure(path, e.getMessage());
			}
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processDataTranferUploadStreamingInProgress() throws HpcException {
		processDataTranferUploadStreamingInProgress(false);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processDataTranferUploadStreamingFailed() throws HpcException {
		// Iterate through the data objects that their data transfer is in-progress.
		List<HpcDataObject> dataObjectsInProgress = dataManagementService.getDataTranferUploadStreamingFailed();
		for (HpcDataObject dataObject : dataObjectsInProgress) {
			String path = dataObject.getAbsolutePath();
			logger.info("Processing data object upload failed via Streaming: {}", path);

			// Process the data object registration failure.
			processDataObjectRegistrationFailure(path,
					"Streaming from S3 / Google Drive / Google Cloud Storage to S3 archive failed");
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processDataTranferUploadStreamingStopped() throws HpcException {
		// Iterate through the data objects that their data transfer (S3 / Google Drive
		// / Google Cloud Storage streaming) has stopped.
		List<HpcDataObject> dataObjectsStreamingStopped = dataManagementService.getDataTranferUploadStreamingStopped();
		for (HpcDataObject dataObject : dataObjectsStreamingStopped) {
			String path = dataObject.getAbsolutePath();
			logger.info("Processing restart upload streaming for data object: {}", path);
			try {
				// Get the system metadata.
				HpcSystemGeneratedMetadata systemGeneratedMetadata = metadataService
						.getDataObjectSystemGeneratedMetadata(path);

				// Transfer the data file.
				HpcDataObjectUploadResponse uploadResponse = dataTransferService.uploadDataObject(
						null,
						toS3UploadSource(
								systemGeneratedMetadata.getDataTransferMethod(),
								systemGeneratedMetadata.getSourceLocation(), systemGeneratedMetadata.getSourceURL(),
								systemGeneratedMetadata.getSourceSize()),
						toGoogleDriveUploadSource(systemGeneratedMetadata.getDataTransferMethod(),
								systemGeneratedMetadata.getSourceLocation(), systemGeneratedMetadata.getSourceSize()),
						toGoogleCloudStorageUploadSource(systemGeneratedMetadata.getDataTransferMethod(),
								systemGeneratedMetadata.getSourceLocation(), systemGeneratedMetadata.getSourceSize()),
						null, null, false, null, null, null, path, systemGeneratedMetadata.getObjectId(),
						systemGeneratedMetadata.getRegistrarId(), systemGeneratedMetadata.getCallerObjectId(),
						systemGeneratedMetadata.getConfigurationId(),
						systemGeneratedMetadata.getS3ArchiveConfigurationId());

				// Update the transfer status and request id.
				metadataService.updateDataObjectSystemGeneratedMetadata(path, uploadResponse.getArchiveLocation(),
						uploadResponse.getDataTransferRequestId(), null, uploadResponse.getDataTransferStatus(), null,
						uploadResponse.getDataTransferStarted(), null, null, null, null, null, null, null);

			} catch (HpcException e) {
				logger.error("Failed to process restart upload streaming for data object:" + path, e);

				// Process the data object registration failure.
				processDataObjectRegistrationFailure(path, e.getMessage());
			}
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processTemporaryArchive() throws HpcException {
		// Iterate through the data objects that their data is in temporary archive.
		List<HpcDataObject> dataObjectsInTemporaryArchive = dataManagementService
				.getDataObjectsUploadInTemporaryArchive();
		logger.info("{} Data Objects Upload In Temporary Archive: {}", dataObjectsInTemporaryArchive.size(),
				dataObjectsInTemporaryArchive);
		uploadDataObjectsFile(dataObjectsInTemporaryArchive, true);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processDataTranferUploadFileSystemReady() throws HpcException {
		// Iterate through the data objects that their data staged in file system for an
		// upload.
		List<HpcDataObject> dataObjectsInFileSystem = dataManagementService.getDataObjectsUploadFileSystemReady();
		logger.info("{} Data Objects Upload from File System - READY: {}", dataObjectsInFileSystem.size(),
				dataObjectsInFileSystem);
		uploadDataObjectsFile(dataObjectsInFileSystem, false);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processDataTransferUploadFileSystemInProgress() throws HpcException {
		// Iterate through the data objects that their data transfer is in progress from
		// file system.
		List<HpcDataObject> dataObjectsInProgress = dataManagementService.getDataObjectsUploadFileSystemInProgress();
		logger.info("{} Data Objects Upload from File System - IN_PROGRESS: {}", dataObjectsInProgress.size(),
				dataObjectsInProgress);

		for (HpcDataObject dataObject : dataObjectsInProgress) {
			String path = dataObject.getAbsolutePath();
			logger.info("Processing data object upload in-progress from file-system: {}", path);
			try {

				// Upload stopped (server shutdown). We just update the status accordingly.
				metadataService.updateDataObjectSystemGeneratedMetadata(path, null, null, null,
						HpcDataTransferUploadStatus.FILE_SYSTEM_READY, null, null, null, null, null, null, null, null,
						null);

			} catch (HpcException e) {
				logger.error("Failed to process data transfer upload in progress from file system:" + path, e);

				// Process the data object registration failure.
				processDataObjectRegistrationFailure(path, e.getMessage());
			}
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void stageHyperfileGlobusDataObjectDownloadTasks() throws HpcException {
		// Iterate through all the data object download tasks that are received and type
		// is GLOBUS.
		processDataObjectDownloadTasks(HpcDataTransferDownloadStatus.HYPERFILE_STAGING, HpcDataTransferType.GLOBUS);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void startGlobusDataObjectDownloadTasks() throws HpcException {
		// Iterate through all the data object download tasks that are received and type
		// is GLOBUS.
		processDataObjectDownloadTasks(HpcDataTransferDownloadStatus.RECEIVED, HpcDataTransferType.GLOBUS);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void startS3DataObjectDownloadTasks() throws HpcException {
		// Iterate through all the data object download tasks that are received and type
		// is S3.
		processDataObjectDownloadTasks(HpcDataTransferDownloadStatus.RECEIVED, HpcDataTransferType.S_3);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void startGoogleDriveDataObjectDownloadTasks() throws HpcException {
		// Iterate through all the data object download tasks that are received and type
		// is GOOGLE_DRIVE.
		processDataObjectDownloadTasks(HpcDataTransferDownloadStatus.RECEIVED, HpcDataTransferType.GOOGLE_DRIVE);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void startGoogleCloudStorageDataObjectDownloadTasks() throws HpcException {
		// Iterate through all the data object download tasks that are received and type
		// is GOOGLE_CLOUD_STORAGE.
		processDataObjectDownloadTasks(HpcDataTransferDownloadStatus.RECEIVED,
				HpcDataTransferType.GOOGLE_CLOUD_STORAGE);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void startAsperaDataObjectDownloadTasks() throws HpcException {
		// Iterate through all the data object download tasks that are received and type
		// is ASPERA.
		processDataObjectDownloadTasks(HpcDataTransferDownloadStatus.RECEIVED, HpcDataTransferType.ASPERA);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void startBoxDataObjectDownloadTasks() throws HpcException {
		// Iterate through all the data object download tasks that are received and type
		// is Box.
		processDataObjectDownloadTasks(HpcDataTransferDownloadStatus.RECEIVED, HpcDataTransferType.BOX);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void completeInProgressDataObjectDownloadTasks() throws HpcException {
		// Iterate through all the data object download tasks that are in-progress.
		processDataObjectDownloadTasks(HpcDataTransferDownloadStatus.IN_PROGRESS, null);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void completeCanceledDataObjectDownloadTasks() throws HpcException {
		// Iterate through all the data object download tasks that are in-progress.
		processDataObjectDownloadTasks(HpcDataTransferDownloadStatus.CANCELED, null);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void restartDataObjectDownloadTasks() throws HpcException {
		// Iterate through all the data object download tasks that are in-progress w/ S3
		// / GoogleDrive / Google Cloud Storage / Aspera transfer.
		for (HpcDataObjectDownloadTask downloadTask : dataTransferService.getDataObjectDownloadTasks()) {
			try {
				String assignedServerId = downloadTask.getS3DownloadTaskServerId();
				if ((StringUtils.isEmpty(assignedServerId) || assignedServerId.equals(serverId))
						&& (downloadTask.getDataTransferType().equals(HpcDataTransferType.S_3)
								|| downloadTask.getDataTransferType().equals(HpcDataTransferType.GOOGLE_DRIVE)
								|| downloadTask.getDataTransferType().equals(HpcDataTransferType.GOOGLE_CLOUD_STORAGE)
								|| downloadTask.getDataTransferType().equals(HpcDataTransferType.ASPERA)
								|| downloadTask.getDataTransferType().equals(HpcDataTransferType.BOX))
						&& downloadTask.getDataTransferStatus().equals(HpcDataTransferDownloadStatus.IN_PROGRESS)) {
					logger.info("Resetting download task: [taskId={}]", downloadTask.getId());
					dataTransferService.resetDataObjectDownloadTask(downloadTask);
				}

			} catch (HpcException e) {
				logger.error("Failed to restart data-object download task: " + downloadTask.getId(), e);
			}
		}

		// Set all in-process indicator to false.
		dataTransferService.resetDataObjectDownloadTasksInProcess();
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void restartCollectionDownloadTasks() throws HpcException {
		// Iterate through all the collection download tasks that are in-process.
		if (Boolean.TRUE.equals(processCollectionDownloadTasksPerformer)) {
			logger.info("Restarting collection download tasks");

			dataTransferService.getCollectionDownloadTasks(HpcCollectionDownloadTaskStatus.RECEIVED, true)
					.forEach(downloadTask -> {
						try {
							dataTransferService.resetCollectionDownloadTaskInProgress(downloadTask.getId());

						} catch (HpcException e) {
							logger.error("Failed to restart collection download task: " + downloadTask.getId(), e);
						}
					});
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processCollectionDownloadTasks() throws HpcException {
		// Iterate through all the collection download requests that were submitted (not
		// processed yet).

		for (HpcCollectionDownloadTask downloadTask : dataTransferService
				.getCollectionDownloadTasks(HpcCollectionDownloadTaskStatus.RECEIVED, false)) {
			boolean markedInProcess = false;
			try {
				logger.info("collection download task: [taskId={}] - started processing [{}]", downloadTask.getId(),
						downloadTask.getType());

				if (dataTransferService.getCollectionDownloadTaskCancellationRequested(downloadTask.getId())) {
					// User requested to cancel this collection download task.
					logger.info("Processing User requested cancellation of task for collection path {}",
							downloadTask.getPath());
					completeCollectionDownloadTask(downloadTask, HpcDownloadResult.CANCELED, "Download request canceled");
					continue;
				}

				// We limit a user to one download (collection breakdown or processing) task at
				// a time for the same collection
				int tasksInProcessForSameCollectionCount = dataTransferService.getCollectionDownloadTasksCountByUserAndPath(
						downloadTask.getUserId(), downloadTask.getPath(), true);
				if (tasksInProcessForSameCollectionCount > 0) {
					// Another collection breakdown or processing task is in-process (other thread)
					// for this same collection for this user.
					logger.info(
							"collection download task: [taskId={}] - Not processing at this time. A download task is already in-process for user {} for collection {}",
							downloadTask.getId(), downloadTask.getUserId(), downloadTask.getPath());
					continue;
				}

				// We also limit a user overall to a configured number of collection download
				// tasks at a time if they are not system admin or group admin
				int totalTasksInProcessCount = dataTransferService
						.getCollectionDownloadTasksCountByUser(downloadTask.getUserId(), true);
				// Get the current user role.
				HpcUserRole currentUserRole = dataManagementSecurityService.getUserRole(downloadTask.getUserId());
				if (maxPermittedInProcessDownloadTasksPerUser > 0
						&& totalTasksInProcessCount >= maxPermittedInProcessDownloadTasksPerUser
						&& !(HpcUserRole.GROUP_ADMIN.equals(currentUserRole)
								|| HpcUserRole.SYSTEM_ADMIN.equals(currentUserRole))) {
					// We have reached the max collection breakdown tasks in-process for this user.
					logger.info(
							"collection download task: [taskId={}] - Not processing at this time. {} download tasks already in-process for user {}",
							downloadTask.getId(), totalTasksInProcessCount, downloadTask.getUserId());
					continue;
				}

				// Mark this collection download task in-process.
				dataTransferService.setCollectionDownloadTaskInProgress(downloadTask.getId(), true);
				markedInProcess = true;

				// Process this collection download task async.
				CompletableFuture.runAsync(() -> {
					AtomicBoolean processingStarted = new AtomicBoolean(false);
					try {
						// Since this is executed in a separate thread. Need to get system-account
						// execution again.
						securityService.executeAsSystemAccount(Optional.empty(), () -> {
							processingStarted.set(true);
							try {
								List<HpcCollectionDownloadTaskItem> downloadItems = null;
								HpcCollectionDownloadBreaker collectionDownloadBreaker = new HpcCollectionDownloadBreaker(
										downloadTask.getId());

								// If this is a retry task, exclude the path that downloaded successfully in the
								// original request.
								Set<String> excludedPaths = getExcludedDownloadTaskItemPaths(downloadTask.getRetryTaskId(),
										downloadTask.getType());

								if (!StringUtils.isEmpty(downloadTask.getRetryTaskId())
										&& downloadTask.getType().equals(HpcDownloadTaskType.DATA_OBJECT_LIST)) {
									downloadItems = retryDownloadTask(downloadTask.getRetryTaskId(), downloadTask.getType(),
											downloadTask.getGlobusDownloadDestination(),
											downloadTask.getS3DownloadDestination(),
											downloadTask.getGoogleDriveDownloadDestination(),
											downloadTask.getGoogleCloudStorageDownloadDestination(),
											downloadTask.getAsperaDownloadDestination(),
											downloadTask.getBoxDownloadDestination(), downloadTask.getUserId(),
											downloadTask.getId());

								} else {
									if(downloadTask.getExternalArchiveFlag()) {
										downloadItems = processExternalDownloadTask(downloadTask);
									} else {
										downloadItems = processInternalDownloadTask(downloadTask, collectionDownloadBreaker, excludedPaths);
									}
								}

								// Verify data objects found under this collection.
								if (downloadItems == null || downloadItems.isEmpty()) {
									// No data objects found under this collection.
									throw new HpcException("No data objects found under collection",
											HpcErrorType.INVALID_REQUEST_INPUT);
								}

								// 'Activate' the collection download request.
								downloadTask.setStatus(HpcCollectionDownloadTaskStatus.ACTIVE);
								downloadTask.getItems().addAll(downloadItems);

								// Persist the collection download task.
								dataTransferService.updateCollectionDownloadTask(downloadTask);

								logger.info("collection download task: [taskId={}] - finished processing [{}]",
										downloadTask.getId(), downloadTask.getType());

							} catch (HpcException | RuntimeException e) {
								logger.error("collection download task: [taskId={}] - Failed to process",
										downloadTask.getId(), e);
								try {
									completeCollectionDownloadTask(downloadTask, HpcDownloadResult.FAILED,
											e instanceof HpcException ? e.getMessage() : e.toString());

								} catch (HpcException | RuntimeException ex) {
									logger.error(
											"collection download task: [taskId={}] - Failed to complete as failed",
											downloadTask.getId(), ex);
									// The task may still be in-process. Reset it (canceling any data object
									// downloads it started), so it is retried. If canceling fails, the task
									// stays in-process until restarted.
									resetCollectionDownloadTaskInProcess(downloadTask.getId());
								}
							}
						});
					} catch (HpcException | RuntimeException e) {
						logger.error("collection download task: [taskId={}] - Failed to execute as system account",
								downloadTask.getId(), e);
						if (!processingStarted.get()) {
							// Failed before processing the task. Clear its in-process indicator, so it is
							// retried. Once started, the task is activated, completed or reset above.
							clearCollectionDownloadTaskInProcess(downloadTask.getId());
						}
					}

				}, collectionDownloadTaskExecutor);

			} catch (HpcException | RuntimeException e) {
				logger.error("collection download task: [taskId={}] - Failed to start processing",
						downloadTask.getId(), e);
				if (markedInProcess) {
					// The async processing was not started (e.g. rejected by the executor). Clear the
					// task's in-process indicator, so it is retried.
					clearCollectionDownloadTaskInProcess(downloadTask.getId());
				}
			}
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void completeCollectionDownloadTasks() throws HpcException {
		// Iterate through all the active collection download requests.
		for (HpcCollectionDownloadTask downloadTask : dataTransferService
				.getCollectionDownloadTasks(HpcCollectionDownloadTaskStatus.ACTIVE)) {
			try {
				boolean downloadCompleted = true;
				int inProgressItemsCount = 0;
				List<HpcDataObjectDownloadTask> globusBunchingReceivedDownloadTasks = new ArrayList<>();

				// Get updated status on download items w/o a result yet.
				Map<String, HpcDownloadTaskStatus> downloadItemsStatus = null;
				try {
					downloadItemsStatus = dataTransferService.getDownloadItemsStatus(downloadTask);

				} catch (HpcException e) {
					logger.error("collection download task: [taskId={}] - Failed to get download items status",
							downloadTask.getId(), e);
					downloadItemsStatus = new HashMap<>();
				}

				// Update status of individual download items in this collection download task.
				for (HpcCollectionDownloadTaskItem downloadItem : downloadTask.getItems()) {
					try {
						if (downloadItem.getResult() == null) {
							// This download item in progress - check its status.
							HpcDownloadTaskStatus downloadItemStatus = downloadItemsStatus
									.get(downloadItem.getDataObjectDownloadTaskId());
							if (downloadItemStatus == null) {
								throw new HpcException("Data object download task status is unknown. Task ID: "
										+ downloadItem.getDataObjectDownloadTaskId() + ". Path: " + downloadItem.getPath(),
										HpcErrorType.UNEXPECTED_ERROR);
							}
							if (!downloadItemStatus.getInProgress()) {
								// This download item is now complete. Update the result.
								downloadItem.setResult(downloadItemStatus.getResult().getResult());
								downloadItem.setMessage(downloadItemStatus.getResult().getMessage());
								downloadItem.setPercentComplete(
										downloadItemStatus.getResult().getResult().equals(HpcDownloadResult.COMPLETED) ? 100
												: 0);
								downloadItem.setEffectiveTransferSpeed(
										downloadItemStatus.getResult().getEffectiveTransferSpeed() > 0
												? downloadItemStatus.getResult().getEffectiveTransferSpeed()
												: null);
								downloadItem.setSize(downloadItemStatus.getResult().getSize());

								if (downloadItem.getResult().equals(HpcDownloadResult.FAILED_PERMISSION_DENIED)) {
									// This item failed because of permission denied.
									// Cancel any pending download items (i.e. items in RECEIVED state).
									dataTransferService.cancelCollectionDownloadTask(downloadTask);
									logger.info("collection download task: [taskId={}] - detected permission denied [{}]",
											downloadTask.getId(), downloadTask.getType().value());
								}

								if (downloadItem.getResult().equals(HpcDownloadResult.FAILED_CREDENTIALS_NEEDED)) {
									// This item failed because of credentials are needed.
									// Cancel any pending download items (i.e. items in RECEIVED state).
									dataTransferService.cancelCollectionDownloadTask(downloadTask);
									logger.info(
											"collection download task: [taskId={}] - detected credentials are needed [{}]",
											downloadTask.getId(), downloadTask.getType().value());
								}

							} else {
								// Update the progress on this download item.
								downloadItem.setSize(downloadItemStatus.getDataObjectDownloadTask().getSize());
								downloadItem.setPercentComplete(
										downloadItemStatus.getDataObjectDownloadTask().getPercentComplete());
								downloadItem.setStagingInProgress(HpcDataTransferType.GLOBUS
										.equals(downloadItemStatus.getDataObjectDownloadTask().getDestinationType())
										&& HpcDataTransferType.S_3.equals(
												downloadItemStatus.getDataObjectDownloadTask().getDataTransferType()) ? true
														: null);
								if (Optional.ofNullable(downloadItem.getStagingInProgress()).orElse(false)) {
									downloadItem.setStagingPercentComplete(
											downloadItemStatus.getDataObjectDownloadTask().getStagingPercentComplete());
								}

								// This item still in progress, so overall download not completed just yet.
								downloadCompleted = false;

								// We count how many items in progress, and how many completed Globus first hop
								// (if this is a collection download to Globus).
								// These counts are used to determine when to trigger a Globus 2nd hop request
								// for the entire collection.
								inProgressItemsCount++;
								if (downloadItemStatus.getDataObjectDownloadTask().getDataTransferStatus()
										.equals(HpcDataTransferDownloadStatus.GLOBUS_BUNCHING)) {
									globusBunchingReceivedDownloadTasks.add(downloadItemStatus.getDataObjectDownloadTask());
								}
							}
						}

					} catch (HpcException e) {
						logger.error("collection download task: [taskId={}] - Failed to check download item status: {}",
								downloadTask.getId(), downloadItem.getPath(), e);
						downloadItem.setResult(HpcDownloadResult.FAILED);
						downloadItem.setMessage(e.getMessage());
					}
				}

				// Update the collection download task.
				if (downloadCompleted) {
					logger.info("Download completed for task for collection path " + downloadTask.getPath());
					completeCollectionDownloadTask(downloadTask);

				} else {
					if (inProgressItemsCount == globusBunchingReceivedDownloadTasks.size()) {
						// A collection download to Globus destination completed first hop of all files.
						// Submit the transfer request (second hop) as a bunch.
						dataTransferService.processCollectionDownloadTaskSecondHopBunch(downloadTask,
								globusBunchingReceivedDownloadTasks);
					}
					dataTransferService.updateCollectionDownloadTask(downloadTask);
				}

			} catch (HpcException | RuntimeException e) {
				logger.error("collection download task: [taskId={}] - Failed to complete / update",
						downloadTask.getId(), e);
			}
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void completeGlobusBunchingCollectionDownloadTasks() throws HpcException {
		// Iterate through all the active collection download requests.
		for (HpcCollectionDownloadTask downloadTask : dataTransferService
				.getCollectionDownloadTasks(HpcCollectionDownloadTaskStatus.GLOBUS_BUNCHING)) {
			try {
				logger.info("Checking completion of bulk download task submitted to Globus in a bunch: {}",
						downloadTask.getId());

				// Get the data transfer download status.
				HpcDataTransferDownloadReport dataTransferDownloadReport = dataTransferService
						.getDataTransferDownloadStatus(HpcDataTransferType.GLOBUS,
								downloadTask.getDataTransferRequestId(), downloadTask.getConfigurationId(), null, true,
								"download task: " + downloadTask.getId() + " - ");

				// Check the status of the data transfer.
				HpcDataTransferDownloadStatus globusBunchingDownloadStatus = dataTransferDownloadReport.getStatus();
				if (!globusBunchingDownloadStatus.equals(HpcDataTransferDownloadStatus.IN_PROGRESS)) {
					// This Globus bunching download task is no longer in-progress - complete it.

					// Determine the download result.
					HpcDownloadResult globusBunchingResult = null;
					if (globusBunchingDownloadStatus.equals(HpcDataTransferDownloadStatus.COMPLETED)) {
						globusBunchingResult = HpcDownloadResult.COMPLETED;
					} else {
						if (Boolean.TRUE.equals(dataTransferDownloadReport.getPermissionDenied())) {
							globusBunchingResult = HpcDownloadResult.FAILED_PERMISSION_DENIED;
						} else {
							globusBunchingResult = HpcDownloadResult.FAILED;
						}
					}

					// Create a set of all successful download source paths in this bunch request.
					HashSet<String> successfulDownloadSourcePaths = new LinkedHashSet<>();
					dataTransferDownloadReport.getSuccessfulItems()
							.forEach(item -> successfulDownloadSourcePaths.add(item.getSourcePath()));

					// Update status of individual download items in this collection download task.
					for (HpcCollectionDownloadTaskItem downloadItem : downloadTask.getItems()) {
						try {
							if (downloadItem.getResult() == null) {
								// This download item is included in the bunch. Update the download result.
								HpcDownloadTaskStatus downloadItemStatus = downloadItem
										.getDataObjectDownloadTaskId() != null
												? dataTransferService.getDownloadTaskStatus(
														downloadItem.getDataObjectDownloadTaskId(),
														HpcDownloadTaskType.DATA_OBJECT)
												: null;

								if (downloadItemStatus == null
										|| downloadItemStatus.getDataObjectDownloadTask() == null) {
									throw new HpcException("Data object download task status is unknown. Task ID: "
											+ downloadItem.getDataObjectDownloadTaskId() + ". Path: "
											+ downloadItem.getPath(), HpcErrorType.UNEXPECTED_ERROR);
								}

								// Complete the individual file download task.
								HpcDataObjectDownloadTask dataObjectDownloadTask = downloadItemStatus
										.getDataObjectDownloadTask();

								// Calculate the individual download item download result. If it's found in the
								// list of successful downloads, it's COMPLETED, otherwise we default to the
								// status of the entire bunch.
								HpcDownloadResult result = successfulDownloadSourcePaths
										.contains(dataObjectDownloadTask.getArchiveLocation().getFileId())
												? HpcDownloadResult.COMPLETED
												: globusBunchingResult;
								String message = result.equals(HpcDownloadResult.COMPLETED) ? null
										: "Globus transfer failed within a bunch request ["
												+ dataTransferDownloadReport.getMessage() + "].";
								Calendar completed = Calendar.getInstance();
								HpcDownloadTaskResult dataObjectDownloadResult = dataTransferService
										.completeDataObjectDownloadTask(dataObjectDownloadTask, result, message,
												completed, dataTransferDownloadReport.getBytesTransferred());

								// Update the download item.
								downloadItem.setResult(dataObjectDownloadResult.getResult());
								downloadItem.setMessage(dataObjectDownloadResult.getMessage());
								downloadItem.setPercentComplete(
										dataObjectDownloadResult.getResult().equals(HpcDownloadResult.COMPLETED) ? 100
												: 0);
								downloadItem.setEffectiveTransferSpeed(
										dataObjectDownloadResult.getEffectiveTransferSpeed() > 0
												? dataObjectDownloadResult.getEffectiveTransferSpeed()
												: null);
							}

						} catch (HpcException e) {
							logger.error("Failed to check collection download item status", e);
							downloadItem.setResult(HpcDownloadResult.FAILED);
							downloadItem.setMessage(e.getMessage());
						}
					}

					completeCollectionDownloadTask(downloadTask);
				}
			} catch (HpcException e) {
				logger.error("Failed to complete bulk download task submitted to Globus in a bunch: {}",
						downloadTask.getId(), e);
			}
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processBulkDataObjectRegistrationTasks() throws HpcException {
		// Iterate through all the bulk data object registration requests that were
		// submitted (not processed yet).
		dataManagementService.getBulkDataObjectRegistrationTasks(HpcBulkDataObjectRegistrationTaskStatus.RECEIVED)
				.forEach(bulkRegistrationTask -> {
					try {
						logger.info("Processing bulk registration task: {}", bulkRegistrationTask.getId());

						// 'Activate' the registration task.
						bulkRegistrationTask.setStatus(HpcBulkDataObjectRegistrationTaskStatus.ACTIVE);

						// Register all items in this bulk registration task.
						bulkRegistrationTask.getItems()
								.forEach(item -> registerDataObject(item, bulkRegistrationTask.getUserId()));

						// Persist the bulk data object registration task.
						dataManagementService.updateBulkDataObjectRegistrationTask(bulkRegistrationTask);

						logger.info("Completed processing bulk registration task: {}. items-count = {}",
								bulkRegistrationTask.getId(), bulkRegistrationTask.getItems().size());

					} catch (HpcException e) {
						logger.error(
								"Failed to process a bulk data object registration: " + bulkRegistrationTask.getId(),
								e);
						completeBulkDataObjectRegistrationTask(bulkRegistrationTask, false, e.getMessage());
					}
				});
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void completeBulkDataObjectRegistrationTasks() throws HpcException {
		// Iterate through all the bulk data object registration requests that are
		// active.
		dataManagementService.getBulkDataObjectRegistrationTasks(HpcBulkDataObjectRegistrationTaskStatus.ACTIVE)
				.forEach(bulkRegistrationTask -> {
					logger.info("Completing bulk registration task: {}", bulkRegistrationTask.getId());

					// Update status of items in this bulk registration task.
					bulkRegistrationTask.getItems().forEach(this::updateRegistrationItemStatus);

					// Check if registration task completed.
					int completedItemsCount = 0;
					for (HpcBulkDataObjectRegistrationItem registrationItem : bulkRegistrationTask.getItems()) {
						if (registrationItem.getTask().getResult() == null) {
							// Task still in progress. Update progress.
							try {
								dataManagementService.updateBulkDataObjectRegistrationTask(bulkRegistrationTask);

							} catch (HpcException e) {
								logger.error("Failed to update data object list task: {}",
										bulkRegistrationTask.getId());
							}
							return;
						}
						if (Boolean.TRUE.equals(registrationItem.getTask().getResult())) {
							completedItemsCount++;
						}
					}

					// Bulk registration task completed.
					int itemsCount = bulkRegistrationTask.getItems().size();
					boolean result = completedItemsCount == itemsCount;
					completeBulkDataObjectRegistrationTask(bulkRegistrationTask, result, result ? null
							: completedItemsCount + " items registered successfully out of " + itemsCount);

					logger.info("Bulk registration task {} - result = {} - completed-items-count = {}",
							bulkRegistrationTask.getId(), result, completedItemsCount);
				});
	}

	@Override
	public void completeSynchronousDataObjectDownloadTask(String taskId, HpcDownloadResult result) throws HpcException {
		HpcDownloadTaskStatus taskStatus = dataTransferService.getDownloadTaskStatus(taskId,
				HpcDownloadTaskType.DATA_OBJECT);
		if (taskStatus == null || taskStatus.getInProgress()) {
			throw new HpcException("Invalid sync download task-id / status: " + taskId,
					HpcErrorType.INVALID_REQUEST_INPUT);
		}

		dataTransferService.completeSynchronousDataObjectDownloadTask(taskStatus.getResult(), result,
				Calendar.getInstance());
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void processEvents() throws HpcException {
		// Get and process the pending notification events.
		for (HpcEvent event : eventService.getEvents()) {
			// Notify all users associated with this event.
			try {
				for (String userId : event.getUserIds()) {
					try {
						// Get the subscription.
						HpcEventType eventType = event.getType();
						HpcNotificationSubscription subscription = notificationService
								.getNotificationSubscription(userId, eventType);
						// If event type is restoration, send out notification regardless of
						// subscription.
						if (eventType.equals(HpcEventType.RESTORE_REQUEST_COMPLETED)
								|| eventType.equals(HpcEventType.RESTORE_REQUEST_FAILED)) {
							subscription = new HpcNotificationSubscription();
							subscription.getNotificationDeliveryMethods().add(HpcNotificationDeliveryMethod.EMAIL);
						}
						if (subscription != null) {
							// Iterate through all the delivery methods the user is subscribed to.
							for (HpcNotificationDeliveryMethod deliveryMethod : subscription
									.getNotificationDeliveryMethods()) {
								// Send notification via this delivery method.
								boolean notificationSent = notificationService.sendNotification(userId, eventType,
										event.getPayloadEntries(), deliveryMethod, null);

								// Create a delivery receipt for this delivery method.
								notificationService.createNotificationDeliveryReceipt(userId, event.getId(),
										deliveryMethod, notificationSent);
							}
						}

					} catch (Exception e) {
						logger.error("Failed to deliver notifications to: {}", userId);
					}
				}

			} finally {
				eventService.archiveEvent(event);
			}
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void generateSummaryReportEvent() throws HpcException {
		List<String> summaryReportUsers = notificationService
				.getNotificationSubscribedUsers(HpcEventType.USAGE_SUMMARY_REPORT);
		if (summaryReportUsers != null && !summaryReportUsers.isEmpty()) {
			HpcReportCriteria criteria = new HpcReportCriteria();
			criteria.setType(HpcReportType.USAGE_SUMMARY);
			eventService.generateReportsEvents(summaryReportUsers, criteria);
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void generateWeeklySummaryReportEvent() throws HpcException {
		List<String> summaryReportByDateUsers = notificationService
				.getNotificationSubscribedUsers(HpcEventType.USAGE_SUMMARY_BY_WEEKLY_REPORT);
		if (summaryReportByDateUsers != null && !summaryReportByDateUsers.isEmpty()) {
			HpcReportCriteria criteria = new HpcReportCriteria();
			criteria.setType(HpcReportType.USAGE_SUMMARY_BY_DATE_RANGE);
			Calendar today = Calendar.getInstance();
			Calendar oneWeekbefore = Calendar.getInstance();
			oneWeekbefore.add(Calendar.DATE, -7);
			criteria.setFromDate(oneWeekbefore);
			criteria.setToDate(today);
			eventService.generateReportsEvents(summaryReportByDateUsers, criteria);
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void generateDocReportEvent() throws HpcException {
		List<String> summaryReportUsers = notificationService
				.getNotificationSubscribedUsers(HpcEventType.USAGE_SUMMARY_BY_DOC_REPORT);
		if (summaryReportUsers != null && !summaryReportUsers.isEmpty()) {
			HpcReportCriteria criteria = new HpcReportCriteria();
			criteria.setType(HpcReportType.USAGE_SUMMARY_BY_DOC);
			eventService.generateReportsEvents(summaryReportUsers, criteria);
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void generateWeeklyDocReportEvent() throws HpcException {
		List<String> summaryReportByDateUsers = notificationService
				.getNotificationSubscribedUsers(HpcEventType.USAGE_SUMMARY_BY_DOC_BY_WEEKLY_REPORT);
		if (summaryReportByDateUsers != null && !summaryReportByDateUsers.isEmpty()) {
			HpcReportCriteria criteria = new HpcReportCriteria();
			criteria.setType(HpcReportType.USAGE_SUMMARY_BY_DOC_BY_DATE_RANGE);
			Calendar today = Calendar.getInstance();
			Calendar oneWeekbefore = Calendar.getInstance();
			oneWeekbefore.add(Calendar.DATE, -7);
			criteria.setFromDate(oneWeekbefore);
			criteria.setToDate(today);
			eventService.generateReportsEvents(summaryReportByDateUsers, criteria);
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void generateUserReportEvent() throws HpcException {
		List<String> summaryReportUsers = notificationService
				.getNotificationSubscribedUsers(HpcEventType.USAGE_SUMMARY_BY_USER_REPORT);
		if (summaryReportUsers != null && !summaryReportUsers.isEmpty()) {
			HpcReportCriteria criteria = new HpcReportCriteria();
			criteria.setType(HpcReportType.USAGE_SUMMARY_BY_USER);
			eventService.generateReportsEvents(summaryReportUsers, criteria);
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void generateWeeklyUserReportEvent() throws HpcException {
		List<String> summaryReportByDateUsers = notificationService
				.getNotificationSubscribedUsers(HpcEventType.USAGE_SUMMARY_BY_USER_BY_WEEKLY_REPORT);
		if (summaryReportByDateUsers != null && !summaryReportByDateUsers.isEmpty()) {
			HpcReportCriteria criteria = new HpcReportCriteria();
			criteria.setType(HpcReportType.USAGE_SUMMARY_BY_USER_BY_DATE_RANGE);
			Calendar today = Calendar.getInstance();
			Calendar oneWeekbefore = Calendar.getInstance();
			oneWeekbefore.add(Calendar.DATE, -7);
			criteria.setFromDate(oneWeekbefore);
			criteria.setToDate(today);
			eventService.generateReportsEvents(summaryReportByDateUsers, criteria);
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void refreshHourlyViews() throws HpcException {
		metadataService.refreshViews();
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void refreshDailyViews() throws HpcException {
		try {
			reportService.refreshViews();
		} finally {
			logger.info("calling detectDupMetadataEntries()");
			try {
				metadataService.detectDupMetadataEntries();
			} catch (HpcException e) {
				notificationService.sendNotification(e);
			}
			logger.info("completed detectDupMetadataEntries()");
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void completeDeepArchiveInProgress() throws HpcException {

		// Iterate through all the deep archive status in progress objects
		List<HpcDataObject> dataObjectsDeepArchiveInProgress = dataManagementService
				.getDataObjectsDeepArchiveInProgress();
		dataObjectsDeepArchiveInProgress.forEach(this::updateDeepArchiveStatus);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void completeRestoreRequest() throws HpcException {

		// Iterate through all the data object download tasks with RESTORE_REQUESTED
		// status
		List<HpcDataObjectDownloadTask> downloadTasks = dataTransferService
				.getDataObjectDownloadTaskByStatus(HpcDataTransferDownloadStatus.RESTORE_REQUESTED);

		for (HpcDataObjectDownloadTask downloadTask : downloadTasks) {
			try {
				logger.info("complete restore task: {} - completing restore_requested", downloadTask.getId());
				completeRestoreRequestedDataObjectDownloadTask(downloadTask);

			} catch (HpcException e) {
				logger.error("restore task: {} - Failed to process", downloadTask.getId(), e);
			}
		}

	}

	@Override
	@HpcExecuteAsSystemAccount
	public void removeDeletedDataObjects() throws HpcException {
		// Get all data objects with data transfer status DELETE_REQUESTED and
		// deleted_date is passed the retention period.
		List<HpcDataObject> deletedDataObjects = dataManagementService.getDeletedDataObjects();
		deletedDataObjects.forEach(this::processDeletedDataObject);
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void recoverStorage() throws HpcException {
		SimpleDateFormat dateFormat = new SimpleDateFormat("MM-dd-yyyy");

		for (HpcDataManagementConfiguration dataManagementConfiguration : securityService
				.getDataManagementConfigurations()) {
			if (dataManagementConfiguration.getStorageRecoveryConfiguration() != null) {
				// Get a list of data objects to recover storage for this data management
				// configuration.
				List<String> dataObjectPaths = null;
				try {
					// Calculate the expiration date for this config.
					Calendar expirationDate = Calendar.getInstance();
					expirationDate.add(Calendar.DATE,
							-(int) dataManagementConfiguration.getStorageRecoveryConfiguration().getExpirationDays());
					String expirationDateStr = dateFormat.format(expirationDate.getTime());

					logger.info("Storage recovery [config: {}] - Started. Expiration Days: {}, Expiration Date: {}",
							dataManagementConfiguration.getId(),
							dataManagementConfiguration.getStorageRecoveryConfiguration().getExpirationDays(),
							expirationDateStr);

					// Create expiration date query.
					HpcMetadataQuery expirationQuery = new HpcMetadataQuery();
					expirationQuery.setAttribute("data_transfer_started");
					expirationQuery.setFormat("MM-DD-YYYY HH24:MI:SS");
					expirationQuery.setOperator(HpcMetadataQueryOperator.TIMESTAMP_LESS_OR_EQUAL);
					expirationQuery.setValue(expirationDateStr);

					// Create the configuration ID query.
					HpcMetadataQuery configIdQuery = new HpcMetadataQuery();
					configIdQuery.setAttribute("configuration_id");
					configIdQuery.setOperator(HpcMetadataQueryOperator.EQUAL);
					configIdQuery.setValue(dataManagementConfiguration.getId());

					// Combine all into a compound query.
					HpcCompoundMetadataQuery storageRecoveryQuery = new HpcCompoundMetadataQuery();
					storageRecoveryQuery.setOperator(HpcCompoundMetadataQueryOperator.AND);
					storageRecoveryQuery.getQueries().add(expirationQuery);
					storageRecoveryQuery.getQueries().add(configIdQuery);
					if (dataManagementConfiguration.getStorageRecoveryConfiguration().getCompoundQuery() != null) {
						storageRecoveryQuery.getCompoundQueries()
								.add(dataManagementConfiguration.getStorageRecoveryConfiguration().getCompoundQuery());
					}

					// Run the compound query to get the data object paths to recover storage for.
					dataObjectPaths = dataSearchService.getDataObjectPaths(storageRecoveryQuery, 1,
							dataSearchService.getDataObjectCount(storageRecoveryQuery));

					logger.info("Storage recovery [config: {}] - {} data objects to recover storage",
							dataManagementConfiguration.getId(), dataObjectPaths.size());

				} catch (HpcException e) {
					logger.error("Storage recovery [config: {}] - failed to query data objects for storage recovery",
							dataManagementConfiguration.getId());
					continue;
				}

				// Recover storage (delete data objects) for this config.
				dataObjectPaths.forEach(path -> {
					try {
						dataManagementBusService.deleteDataObject(path, true,
								dataManagementConfiguration.getStorageRecoveryConfiguration());
						logger.info("Storage recovery [config: {}] - completed for path: {}",
								dataManagementConfiguration.getId(), path);

					} catch (HpcException e) {
						logger.error("Storage recovery [config: {}] - failed for path: {}",
								dataManagementConfiguration.getId(), path, e);
					}
				});

				logger.info("Storage recovery [config: {}] - Completed", dataManagementConfiguration.getId());
			}
		}
	}

	@Override
	@HpcExecuteAsSystemAccount
	public void removeGoogleAccessTokens() throws HpcException {
		// Removes google access token retained for retries beyond the retention period.
		dataTransferService.removeGoogleAccessTokens();
	}
	
	@Override
	public void closeConnection() {
		dataManagementService.closeConnection();
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * process data object download task in process or received
	 * 
	 * @param dataTransferStatus The data transfer status to process from the
	 *                           download task
	 * @param dataTransferType   The data transfer type to process from the download
	 *                           task
	 * @throws HpcException on service failure.
	 */
	private void processDataObjectDownloadTasks(HpcDataTransferDownloadStatus dataTransferStatus,
			HpcDataTransferType dataTransferType) throws HpcException {
		// Iterate through all the data object download tasks that are in-progress.
		List<HpcDataObjectDownloadTask> downloadTasks = null;
		Date runTimestamp = new Date();
		do {
			downloadTasks = dataTransferService.getNextDataObjectDownloadTask(dataTransferStatus, dataTransferType,
					runTimestamp);
			if (!CollectionUtils.isEmpty(downloadTasks)) {
				HpcDataObjectDownloadTask downloadTask = downloadTasks.get(0);
				try {
					// First mark the task as picked up in this run so we don't pick up the same
					// record. For tasks in RECEIVED status (which are processed concurrently in
					// separate threads), we set their in-process indicator to true so they are
					// not picked up by another thread.
					boolean updated = dataTransferService.markProcessedDataObjectDownloadTask(downloadTask,
							dataTransferType, true);

					switch (downloadTask.getDataTransferStatus()) {
					case RECEIVED:
						if (updated) {
							logger.info(
									"download task: [taskId={}] - marked for in-process [transfer-type={}, destination-type={}]",
									downloadTask.getId(), downloadTask.getDataTransferType(),
									downloadTask.getDestinationType());
						} else {
							// This task is in-process by another server. Skip it.
							logger.info(
									"download task: [taskId={}] - in-process by another server [transfer-type={}, destination-type={}]",
									downloadTask.getId(), downloadTask.getDataTransferType(),
									downloadTask.getDestinationType());
							break;
						}

						if (!StringUtils.isEmpty(downloadTask.getCollectionDownloadTaskId())
								&& dataTransferService.getCollectionDownloadTaskCancellationRequested(
										downloadTask.getCollectionDownloadTaskId())) {
							// A cancellation request was submitted for the collection download task
							// containing this request.
							// We don't pick it up as it will get cancelled soon.
							logger.info(
									"download task: [taskId={}] - A cancelleation request submitted for the collection download task {} [transfer-type={}, destination-type={}]",
									downloadTask.getId(), downloadTask.getCollectionDownloadTaskId(),
									downloadTask.getDataTransferType(), downloadTask.getDestinationType());
							dataTransferService
									.cancelCollectionDownloadTaskItems(downloadTask.getCollectionDownloadTaskId());
							markProcessedDataObjectDownloadTask(downloadTask, dataTransferType, false);
							break;
						}

						if (downloadTask.getDataTransferType().equals(HpcDataTransferType.GLOBUS)) {
							try {
								logger.info(
										"download task: [taskId={}] - continuing [transfer-type={}, destination-type={}]",
										downloadTask.getId(), downloadTask.getDataTransferType(),
										downloadTask.getDestinationType());
								if (!dataTransferService.continueDataObjectDownloadTask(downloadTask)) {
									logger.info(
											"GLOBUS transfers are not accepted at this time. Stop iterating through the Globus tasks");
									return;
								}

							} catch (HpcException e) {
								logger.error(
										"download task: [taskId={}] - Failed to process [transfer-type={}, destination-type={}]",
										downloadTask.getId(), downloadTask.getDataTransferType(),
										downloadTask.getDestinationType(), e);
							} finally {
								markProcessedDataObjectDownloadTask(downloadTask, dataTransferType, false);
							}
							break;
						}

						CompletableFuture.runAsync(() -> {
							try {
								// Since this is executed in a separate thread. Need to get system-account
								// execution again.
								securityService.executeAsSystemAccount(Optional.empty(), () -> {
									try {
										logger.info(
												"download task: [taskId={}] - continuing [transfer-type={}, destination-type={}]",
												downloadTask.getId(), downloadTask.getDataTransferType(),
												downloadTask.getDestinationType());
										dataTransferService.continueDataObjectDownloadTask(downloadTask);

									} catch (HpcException | RuntimeException e) {
										logger.error(
												"download task: [taskId={}] - Failed to process [transfer-type={}, destination-type={}]",
												downloadTask.getId(), downloadTask.getDataTransferType(),
												downloadTask.getDestinationType(), e);
									}
								});
							} catch (HpcException | RuntimeException e) {
								logger.error(
										"download task: [taskId={}] - Failed to execute as system account [transfer-type={}, destination-type={}]",
										downloadTask.getId(), downloadTask.getDataTransferType(),
										downloadTask.getDestinationType(), e);
							} finally {
								try {
									logger.debug(
											"download task: [taskId={}] - finally block called: to markProcessedDataObjectDownloadTask in-process=false [transfer-type={}]",
											downloadTask.getId(), downloadTask.getDataTransferType());
									dataTransferService.markProcessedDataObjectDownloadTask(downloadTask,
											dataTransferType, false);

								} catch (HpcException e) {
									logger.error(
											"download task: [taskId={}] - Failed to reset in-process indicator [transfer-type={}, destination-type={}]",
											downloadTask.getId(), downloadTask.getDataTransferType(),
											downloadTask.getDestinationType(), e);
								}
							}

						}, dataObjectDownloadTaskExecutor);
						break;

					case IN_PROGRESS:
						logger.info(
								"download task: [taskId={}] - completing in-progress [transfer-type={}, destination-type={}]",
								downloadTask.getId(), downloadTask.getDataTransferType(),
								downloadTask.getDestinationType());
						completeInProgressDataObjectDownloadTask(downloadTask);
						break;

					case CANCELED:
						logger.info(
								"download task: [taskId={}] - completing cancelation [transfer-type={}, destination-type={}]",
								downloadTask.getId(), downloadTask.getDataTransferType(),
								downloadTask.getDestinationType());
						completeCanceledDataObjectDownloadTask(downloadTask);
						break;

					case HYPERFILE_STAGING:
						logger.info(
								"download task: [taskId={}] - hyperfile staging [transfer-type={}, destination-type={}]",
								downloadTask.getId(), downloadTask.getDataTransferType(),
								downloadTask.getDestinationType());
						dataTransferService.stageHyperfileDataObjectDownloadTask(downloadTask);
						break;

					default:
						throw new HpcException("Unexpected data transfer download status ["
								+ downloadTask.getDataTransferStatus() + "] for task: " + downloadTask.getId(),
								HpcErrorType.UNEXPECTED_ERROR);
					}

				} catch (HpcException e) {
					logger.error(
							"download task: [taskId={}] - Failed to process [transfer-type={}, destination-type={}]",
							downloadTask.getId(), downloadTask.getDataTransferType(), downloadTask.getDestinationType(),
							e);
				}
			}
		} while (!CollectionUtils.isEmpty(downloadTasks));
	}

	/**
	 * add data transfer upload event.
	 *
	 * @param userId                 The user ID.
	 * @param path                   The data object path.
	 * @param dataTransferStatus     The data transfer upload status.
	 * @param sourceLocation         (Optional) The data transfer source location.
	 * @param dataTransferCompleted  (Optional) The time the data upload completed.
	 * @param dataTransferType       The type of data transfer last used to upload
	 *                               (Globus, S3, etc).
	 * @param configurationId        The data management configuration ID.
	 * @param sourceDataTransferType The type of source the file was uploaded from
	 *                               (S3 or Globus)
	 */
	private void addDataTransferUploadEvent(String userId, String path, HpcDataTransferUploadStatus dataTransferStatus,
			HpcFileLocation sourceLocation, Calendar dataTransferCompleted, HpcDataTransferType dataTransferType,
			String configurationId, HpcDataTransferType sourceDataTransferType) {
		setFileContainerName(sourceDataTransferType, configurationId, sourceLocation);
		try {
			switch (dataTransferStatus) {
			case ARCHIVED:
				HpcDataManagementConfiguration dataManagementConfiguration = dataManagementService
						.getDataManagementConfiguration(configurationId);
				// Generate the download URL.
				HpcDataObjectDownloadResponseDTO downloadRequestURL = null;
				if (dataManagementConfiguration.getRegistrationEventWithDownloadRequestURL()) {
					try {
						downloadRequestURL = dataManagementBusService.generateDownloadRequestURL(path);

					} catch (HpcException e) {
						logger.error(
								"addDataTransferUploadEvent: {} - Failed to generate presigned download URL [transfer-type={}, transfer-status={}]",
								path, dataTransferType, dataTransferStatus, e);
					}

				} else {
					logger.info("Generating download URL not required for {}", path);
				}

				eventService.addDataTransferUploadArchivedEvent(userId, path, sourceLocation, dataTransferCompleted,
						downloadRequestURL != null ? downloadRequestURL.getDownloadRequestURL() : null,
						downloadRequestURL != null ? downloadRequestURL.getSize().toString() : null,
						dataManagementConfiguration.getDoc());
				break;

			case IN_TEMPORARY_ARCHIVE:
				eventService.addDataTransferUploadInTemporaryArchiveEvent(userId, path);
				break;

			case FAILED:
				eventService.addDataTransferUploadFailedEvent(userId, path, sourceLocation, dataTransferCompleted,
						dataTransferType.value() + " failure");
				break;

			case URL_GENERATED:
				eventService.addDataTransferUploadURLExpiredEvent(userId, path);
				break;

			default:
				logger.error("Unexpected data transfer status: {}", dataTransferStatus);
			}

		} catch (HpcException e) {
			logger.error("Failed to add a data transfer upload event", e);
		}
	}

	/**
	 * add bulk data object registration event.
	 *
	 * @param registrationTask The bulk registration task.
	 * @param result           The bulk registration result.
	 * @param message          A failure message.
	 * @param completed        The completion time.
	 */
	private void addBulkDataObjectRegistrationEvent(HpcBulkDataObjectRegistrationTask registrationTask, boolean result,
			String message, Calendar completed) {

		// Format the task ID. If the caller provided a UI URL, then use it to construct
		// a URL link to view this task on UI.
		String taskId = registrationTask.getId();
		if (!StringUtils.isEmpty(registrationTask.getUiURL())) {
			taskId = "<a href=\"" + registrationTask.getUiURL().replaceAll("\\{task_id\\}", taskId) + "\">" + taskId
					+ "</a>";
		}

		try {
			if (result) {
				// Update the source's file container name on all registration items (so that it
				// will be displayed in the notification).
				registrationTask.getItems().forEach(item -> {
					String configurationId = dataManagementService
							.findDataManagementConfigurationId(item.getTask().getPath());
					HpcFileLocation fileLocation = null;
					HpcDataTransferType dataTransferType = null;
					if (item.getRequest().getGlobusUploadSource() != null) {
						fileLocation = item.getRequest().getGlobusUploadSource().getSourceLocation();
						dataTransferType = HpcDataTransferType.GLOBUS;
					} else if (item.getRequest().getS3UploadSource() != null) {
						fileLocation = item.getRequest().getS3UploadSource().getSourceLocation();
						dataTransferType = HpcDataTransferType.S_3;
					}
					setFileContainerName(dataTransferType, configurationId, fileLocation);
				});

				eventService.addBulkDataObjectRegistrationCompletedEvent(registrationTask.getUserId(), taskId,
						registrationTask.getItems(), completed);
			} else {
				eventService.addBulkDataObjectRegistrationFailedEvent(registrationTask.getUserId(), taskId, completed,
						message);
			}

		} catch (HpcException e) {
			logger.error("Failed to add a data transfer upload event", e);
		}
	}

	/**
	 * add data transfer download event.
	 *
	 * @param userId                The user ID.
	 * @param path                  The collection or data objection path.
	 * @param downloadTaskType      The download task type.
	 * @param downloadTaskId        The download task ID.
	 * @param dataTransferType      The data transfer type,
	 * @param configurationId       The data management configuration ID.
	 * @param result                The download result (completed, failed or
	 *                              canceled).
	 * @param message               A failure message.
	 * @param destinationLocation   The download destination location.
	 * @param dataTransferCompleted The download completion time.
	 * @param destinationType       The destination type.
	 */
	private void addDataTransferDownloadEvent(String userId, String path, HpcDownloadTaskType downloadTaskType,
			String downloadTaskId, HpcDataTransferType dataTransferType, String configurationId,
			HpcDownloadResult result, String message, HpcFileLocation destinationLocation,
			Calendar dataTransferCompleted, HpcDataTransferType destinationType) {
		setFileContainerName(dataTransferType, configurationId, destinationLocation);
		try {
			if (result.equals(HpcDownloadResult.COMPLETED)) {
				eventService.addDataTransferDownloadCompletedEvent(userId, path, downloadTaskType, downloadTaskId,
						destinationLocation, dataTransferCompleted, destinationType);
			} else {
				eventService.addDataTransferDownloadFailedEvent(userId, path, downloadTaskType, result, downloadTaskId,
						destinationLocation, dataTransferCompleted, message, destinationType);
			}

		} catch (HpcException e) {
			logger.error("Failed to add a data transfer download event", e);
		}
	}

	/**
	 * Download a collection. Traverse the collection tree and submit download
	 * request to all files in the tree.
	 *
	 * @param collection                                The collection to download.
	 * @param globusDownloadDestination                 The user requested Glopbus
	 *                                                  download destination.
	 * @param s3DownloadDestination                     The user requested S3
	 *                                                  download destination.
	 * @param googleDriveDownloadDestination            The user requested Google
	 *                                                  Drive download destination.
	 * @param googleCloudStorageDownloadDestination     The user requested Google
	 *                                                  Cloud Storage download
	 *                                                  destination.
	 * @param asperaDownloadDestination                 The user requested Aspera
	 *                                                  download destination.
	 * @param boxDownloadDestination                    The user requested Box
	 *                                                  download destination.
	 * @param appendPathToDownloadDestination           If true, the absolute object
	 *                                                  path will be used in the
	 *                                                  destination path, otherwise
	 *                                                  just the object name will be
	 *                                                  used.
	 * @param appendCollectionNameToDownloadDestination If true, the collection name
	 *                                                  containing the data object
	 *                                                  will be used in the
	 *                                                  destination path, otherwise
	 *                                                  just the object name will be
	 *                                                  used.
	 * @param userId                                    The user ID who requested
	 *                                                  the collection download.
	 * @param collectionDownloadBreaker                 A collection download
	 *                                                  breaker instance.
	 * @param collectionDownloadTaskId                  The collection download task
	 *                                                  ID this data object download
	 *                                                  request is part of
	 * @param excludedPaths                             List of paths to exclude
	 *                                                  from the download (this is
	 *                                                  in the case of a retry, not
	 *                                                  re-downloading items that
	 *                                                  already completed).
	 * @return The download task items (each item represent a data-object download
	 *         under the collection).
	 * @throws HpcException on service failure.
	 */
	private List<HpcCollectionDownloadTaskItem> downloadCollection(HpcCollection collection,
			HpcGlobusDownloadDestination globusDownloadDestination, HpcS3DownloadDestination s3DownloadDestination,
			HpcGoogleDownloadDestination googleDriveDownloadDestination,
			HpcGoogleDownloadDestination googleCloudStorageDownloadDestination,
			HpcAsperaDownloadDestination asperaDownloadDestination, HpcBoxDownloadDestination boxDownloadDestination,
			boolean appendPathToDownloadDestination, boolean appendCollectionNameToDownloadDestination, String userId,
			HpcCollectionDownloadBreaker collectionDownloadBreaker, String collectionDownloadTaskId,
			Set<String> excludedPaths) throws HpcException {
		List<HpcCollectionDownloadTaskItem> downloadItems = new ArrayList<>();

		logger.info("Processing collection download task {}: Excluded Paths: {}", collectionDownloadTaskId,
				excludedPaths);

		// Iterate through the data objects in the collection and download them.
		for (HpcCollectionListingEntry dataObjectEntry : collection.getDataObjects()) {
			if (excludedPaths.contains(dataObjectEntry.getPath())) {
				// This file was successfully downloaded in the original run. No need to
				// download in this retry attempt.
				logger.info(
						"Processing collection download retry task {}: Skip file that was successfully completed in original request: {}",
						collectionDownloadTaskId, dataObjectEntry.getPath());
			} else {
				// Download this file. It was not previously successfully downloaded in case
				// this is a retry request.
				HpcCollectionDownloadTaskItem downloadItem = downloadDataObject(dataObjectEntry.getPath(),
						globusDownloadDestination, s3DownloadDestination, googleDriveDownloadDestination,
						googleCloudStorageDownloadDestination, asperaDownloadDestination, boxDownloadDestination,
						appendPathToDownloadDestination, appendCollectionNameToDownloadDestination, userId, null,
						collectionDownloadTaskId, false);
				downloadItems.add(downloadItem);
				if (collectionDownloadBreaker.abortDownload(downloadItem)) {
					// Need to abort collection download processing. Cancel and return the items
					// processed so
					// far.
					dataTransferService.cancelCollectionDownloadTaskItems(collectionDownloadTaskId);
					logger.info("Processing collection download task [taskId={}] aborted", collectionDownloadTaskId);
					return downloadItems;
				}
			}
		}

		// Iterate through the sub-collections and download them.
		for (HpcCollectionListingEntry subCollectionEntry : collection.getSubCollections()) {
			String subCollectionPath = subCollectionEntry.getPath();

			// Get the System generated metadata of the sub-collection.
			HpcSystemGeneratedMetadata metadata = metadataService
					.getCollectionSystemGeneratedMetadata(subCollectionPath);

			// Get the sub-collection.
			HpcCollection subCollection = dataManagementService.getFullCollection(subCollectionPath,
					metadata.getLinkSourcePath());

			if (subCollection != null) {
				// Download this sub-collection.
				downloadItems.addAll(downloadCollection(subCollection,
						calculateGlobusDownloadDestination(globusDownloadDestination, subCollectionPath,
								appendPathToDownloadDestination, appendCollectionNameToDownloadDestination, true, null),
						calculateS3DownloadDestination(s3DownloadDestination, subCollectionPath,
								appendPathToDownloadDestination, appendCollectionNameToDownloadDestination, true, null),
						calculateGoogleDriveDownloadDestination(googleDriveDownloadDestination, subCollectionPath,
								appendPathToDownloadDestination, appendCollectionNameToDownloadDestination, true, null),
						calculateGoogleCloudStorageDownloadDestination(googleCloudStorageDownloadDestination,
								subCollectionPath, appendPathToDownloadDestination,
								appendCollectionNameToDownloadDestination, true, null),
						calculateAsperaDownloadDestination(asperaDownloadDestination, subCollectionPath,
								appendPathToDownloadDestination, appendCollectionNameToDownloadDestination, true, null),
						calculateBoxDownloadDestination(boxDownloadDestination, subCollectionPath,
								appendPathToDownloadDestination, appendCollectionNameToDownloadDestination, true, null),
						appendPathToDownloadDestination, false, userId, collectionDownloadBreaker,
						collectionDownloadTaskId, excludedPaths));
			}
		}

		logger.info("Processing collection download task [{}] completed", collectionDownloadTaskId);
		return downloadItems;
	}

	/**
	 * Download a list of data objects.
	 *
	 * @param dataObjectPaths                           The list of data object path
	 *                                                  to download.
	 * @param globusDownloadDestination                 The user requested Globus
	 *                                                  download destination.
	 * @param s3DownloadDestination                     The user requested S3
	 *                                                  download destination.
	 * @param googleDriveDownloadDestination            The user requested Google
	 *                                                  Drive download destination.
	 * @param googleCloudStorageDownloadDestination     The user requested Google
	 *                                                  Cloud Storage download
	 *                                                  destination.
	 * @param asperaDownloadDestination                 The user requested Aspera
	 *                                                  download destination.
	 * @param boxDownloadDestination                    The user requested Box
	 *                                                  download destination.
	 * @param appendPathToDownloadDestination           If true, the absolute object
	 *                                                  path will be used in the
	 *                                                  destination path, otherwise
	 *                                                  just the object name will be
	 *                                                  used.
	 * @param appendCollectionNameToDownloadDestination If true, the collection name
	 *                                                  containing the data object
	 *                                                  will be used in the
	 *                                                  destination path, otherwise
	 *                                                  just the object name will be
	 *                                                  used.
	 * @param userId                                    The user ID who requested
	 *                                                  the collection download.
	 * @param collectionDownloadTaskId                  The collection download task
	 *                                                  ID this data object download
	 *                                                  request is part of
	 * @return The download task items (each item represent a data-object download
	 *         from the requested list).
	 * @throws HpcException on service failure.
	 */
	private List<HpcCollectionDownloadTaskItem> downloadDataObjects(List<String> dataObjectPaths,
			HpcGlobusDownloadDestination globusDownloadDestination, HpcS3DownloadDestination s3DownloadDestination,
			HpcGoogleDownloadDestination googleDriveDownloadDestination,
			HpcGoogleDownloadDestination googleCloudStorageDownloadDestination,
			HpcAsperaDownloadDestination asperaDownloadDestination, HpcBoxDownloadDestination boxDownloadDestination,
			boolean appendPathToDownloadDestination, boolean appendCollectionNameToDownloadDestination, String userId,
			String collectionDownloadTaskId) throws HpcException {
		List<HpcCollectionDownloadTaskItem> downloadItems = new ArrayList<>();

		// Iterate through the data objects in the collection and download them.
		for (String dataObjectPath : dataObjectPaths) {
			HpcCollectionDownloadTaskItem downloadItem = downloadDataObject(dataObjectPath, globusDownloadDestination,
					s3DownloadDestination, googleDriveDownloadDestination, googleCloudStorageDownloadDestination,
					asperaDownloadDestination, boxDownloadDestination, appendPathToDownloadDestination,
					appendCollectionNameToDownloadDestination, userId, null, collectionDownloadTaskId, false);
			downloadItems.add(downloadItem);
		}

		return downloadItems;
	}

	/**
	 * Download the data objects that failed to download in a given
	 * collection/data-objects download task
	 *
	 * @param retryTaskId                           The task ID to retry downloading
	 *                                              all failed items.
	 * @param retryTaskType                         The retry download task type.
	 * @param globusDownloadDestination             The user requested Globus
	 *                                              download destination.
	 * @param s3DownloadDestination                 The user requested S3 download
	 *                                              destination.
	 * @param googleDriveDownloadDestination        The user requested Google Drive
	 *                                              download destination.
	 * @param googleCloudStorageDownloadDestination The user requested Google Cloud
	 *                                              Storage download destination.
	 * @param asperaDownloadDestination             The user requested Aspera
	 *                                              download destination.
	 * @param boxDownloadDestination                The user requested Box download
	 *                                              destination.
	 * @param userId                                The user ID who requested the
	 *                                              collection download.
	 * @param collectionDownloadTaskId              The collection download task ID
	 *                                              this data object download
	 *                                              request is part of
	 * @return The download task items (each item represent a data-object download
	 *         from the failed items of the task to be retried).
	 * @throws HpcException on service failure.
	 */
	private List<HpcCollectionDownloadTaskItem> retryDownloadTask(String retryTaskId, HpcDownloadTaskType retryTaskType,
			HpcGlobusDownloadDestination globusDownloadDestination, HpcS3DownloadDestination s3DownloadDestination,
			HpcGoogleDownloadDestination googleDriveDownloadDestination,
			HpcGoogleDownloadDestination googleCloudStorageDownloadDestination,
			HpcAsperaDownloadDestination asperaDownloadDestination, HpcBoxDownloadDestination boxDownloadDestination,
			String userId, String collectionDownloadTaskId) throws HpcException {

		HpcCollectionDownloadStatusDTO retryTaskStatus = retryTaskType.equals(HpcDownloadTaskType.COLLECTION)
				? dataManagementBusService.getCollectionDownloadStatus(retryTaskId)
				: dataManagementBusService.getDataObjectsOrCollectionsDownloadStatus(retryTaskId);

		// Validate there are tasks to retry.
		if (retryTaskStatus == null) {
			throw new HpcException("No task found", HpcErrorType.INVALID_REQUEST_INPUT);
		}

		if (retryTaskStatus.getFailedItems().isEmpty() && retryTaskStatus.getCanceledItems().isEmpty()) {
			throw new HpcException("No failed/canceled items found in task", HpcErrorType.INVALID_REQUEST_INPUT);
		}

		// Create a single list of items to be retried - failed and optionally the
		// canceled items.
		List<HpcCollectionDownloadTaskItem> retryItems = new ArrayList<>();
		retryItems.addAll(retryTaskStatus.getFailedItems());
		retryItems.addAll(retryTaskStatus.getCanceledItems());

		// Iterate through the items to be retried, and retry them.
		List<HpcCollectionDownloadTaskItem> downloadItems = new ArrayList<>();
		for (HpcCollectionDownloadTaskItem retryItem : retryItems) {
			HpcCollectionDownloadTaskItem downloadItem = downloadDataObject(retryItem.getPath(),
					globusDownloadDestination, s3DownloadDestination, googleDriveDownloadDestination,
					googleCloudStorageDownloadDestination, asperaDownloadDestination, boxDownloadDestination, false,
					false, userId, retryItem.getDestinationLocation(), collectionDownloadTaskId, false);
			downloadItems.add(downloadItem);
		}

		return downloadItems;
	}

	/**
	 * Get a list of path to exclude from retry because they were successful in the
	 * initial download task.
	 *
	 * @param retryTaskId   The task ID to retry downloading all failed items.
	 * @param retryTaskType The retry download task type.
	 * @return List of path to exclude from download retry
	 * @throws HpcException on service failure.
	 */
	private Set<String> getExcludedDownloadTaskItemPaths(String retryTaskId, HpcDownloadTaskType retryTaskType)
			throws HpcException {
		Set<String> excludedPaths = new HashSet<>();
		return getExcludedDownloadTaskItemPaths(retryTaskId, retryTaskType, excludedPaths);
	}

	private Set<String> getExcludedDownloadTaskItemPaths(String retryTaskId, HpcDownloadTaskType retryTaskType,
			Set<String> excludedPaths) throws HpcException {
		if (!StringUtils.isEmpty(retryTaskId) && retryTaskType != null) {
			HpcCollectionDownloadStatusDTO retryTaskStatus = retryTaskType.equals(HpcDownloadTaskType.COLLECTION)
					? dataManagementBusService.getCollectionDownloadStatus(retryTaskId)
					: dataManagementBusService.getDataObjectsOrCollectionsDownloadStatus(retryTaskId);

			if (retryTaskStatus == null) {
				throw new HpcException("No task found: " + retryTaskId + " " + retryTaskType,
						HpcErrorType.INVALID_REQUEST_INPUT);
			}

			retryTaskStatus.getCompletedItems().forEach(item -> excludedPaths.add(item.getPath()));

			// Call this method recursively in case this was a 'retry of retry' situation,
			// so make sure we exclude
			// all successful downloads in this chain of retries.
			return getExcludedDownloadTaskItemPaths(retryTaskStatus.getRetryTaskId(), retryTaskType, excludedPaths);
		}

		return excludedPaths;
	}

	/**
	 * Download a data object.
	 *
	 * @param path                                      The data object path.
	 * @param globusDownloadDestination                 The user requested Globus
	 *                                                  download destination.
	 * @param s3DownloadDestination                     The user requested S3
	 *                                                  download destination.
	 * @param googleDriveDownloadDestination            The user requested Google
	 *                                                  Drive download destination.
	 * @param googleCloudStorageDownloadDestination     The user requested Google
	 *                                                  Cloud storage download
	 *                                                  destination.
	 * @param asperaDownloadDestination                 The user requested Aspera
	 *                                                  download destination.
	 * @param boxDownloadDestination                    The user requested Box
	 *                                                  download destination.
	 * @param appendPathToDownloadDestination           If true, the absolute object
	 *                                                  path will be used in the
	 *                                                  destination path, otherwise
	 *                                                  just the object name will be
	 *                                                  used.
	 * @param appendCollectionNameToDownloadDestination If true, the collection name
	 *                                                  containing the data object
	 *                                                  will be used in the
	 *                                                  destination path, otherwise
	 *                                                  just the object name will be
	 *                                                  used.
	 * @param userId                                    The user ID who requested
	 *                                                  the collection download.
	 * @param retryDestinationLocation                  (Optional) A retry
	 *                                                  destination location -
	 *                                                  download retry is always
	 *                                                  attempted into the original
	 *                                                  calculated download
	 *                                                  destination.
	 * @param collectionDownloadTaskId                  The collection download task
	 *                                                  ID this data object download
	 *                                                  request is part of
	 * @param externalArchiveFlag                        Indicates if the data object is in an external archive.
	 * @return The download task item.
	 */
	private HpcCollectionDownloadTaskItem downloadDataObject(String path,
			HpcGlobusDownloadDestination globusDownloadDestination, HpcS3DownloadDestination s3DownloadDestination,
			HpcGoogleDownloadDestination googleDriveDownloadDestination,
			HpcGoogleDownloadDestination googleCloudStorageDownloadDestination,
			HpcAsperaDownloadDestination asperaDownloadDestination, HpcBoxDownloadDestination boxDownloadDestination,
			boolean appendPathToDownloadDestination, boolean appendCollectionNameToDownloadDestination, String userId,
			HpcFileLocation retryDestinationLocation, String collectionDownloadTaskId, boolean externalArchiveFlag) {
		HpcDownloadRequestDTO dataObjectDownloadRequest = new HpcDownloadRequestDTO();
		dataObjectDownloadRequest.setGlobusDownloadDestination(
				calculateGlobusDownloadDestination(globusDownloadDestination, path, appendPathToDownloadDestination,
						appendCollectionNameToDownloadDestination, false, retryDestinationLocation));
		dataObjectDownloadRequest.setS3DownloadDestination(
				calculateS3DownloadDestination(s3DownloadDestination, path, appendPathToDownloadDestination,
						appendCollectionNameToDownloadDestination, false, retryDestinationLocation));
		dataObjectDownloadRequest.setGoogleDriveDownloadDestination(calculateGoogleDriveDownloadDestination(
				googleDriveDownloadDestination, path, appendPathToDownloadDestination,
				appendCollectionNameToDownloadDestination, false, retryDestinationLocation));
		dataObjectDownloadRequest.setGoogleCloudStorageDownloadDestination(
				calculateGoogleCloudStorageDownloadDestination(googleCloudStorageDownloadDestination, path,
						appendPathToDownloadDestination, appendCollectionNameToDownloadDestination, false,
						retryDestinationLocation));
		dataObjectDownloadRequest.setAsperaDownloadDestination(
				calculateAsperaDownloadDestination(asperaDownloadDestination, path, appendPathToDownloadDestination,
						appendCollectionNameToDownloadDestination, false, retryDestinationLocation));
		dataObjectDownloadRequest.setBoxDownloadDestination(
				calculateBoxDownloadDestination(boxDownloadDestination, path, appendPathToDownloadDestination,
						appendCollectionNameToDownloadDestination, false, retryDestinationLocation));

		// Instantiate a download item for this data object.
		HpcCollectionDownloadTaskItem downloadItem = new HpcCollectionDownloadTaskItem();
		downloadItem.setPath(path);

		// Download this data object.
		try {
			HpcDataObjectDownloadResponseDTO dataObjectDownloadResponse = dataManagementBusService.downloadDataObject(
					path, dataObjectDownloadRequest, null, userId, null, false, collectionDownloadTaskId, externalArchiveFlag);

			downloadItem.setDataObjectDownloadTaskId(dataObjectDownloadResponse.getTaskId());
			downloadItem.setDestinationLocation(dataObjectDownloadResponse.getDestinationLocation());
			downloadItem.setRestoreInProgress(dataObjectDownloadResponse.getRestoreInProgress());

		} catch (Exception e) {
			// Data object download failed.
			logger.error("Failed to download data object in a collection", e);

			downloadItem.setResult(HpcDownloadResult.FAILED);
			HpcFileLocation destinationLocation = null;
			if (globusDownloadDestination != null) {
				destinationLocation = globusDownloadDestination.getDestinationLocation();
			} else if (s3DownloadDestination != null) {
				destinationLocation = s3DownloadDestination.getDestinationLocation();
			} else if (googleDriveDownloadDestination != null) {
				destinationLocation = googleDriveDownloadDestination.getDestinationLocation();
			} else if (googleCloudStorageDownloadDestination != null) {
				destinationLocation = googleCloudStorageDownloadDestination.getDestinationLocation();
			} else if (asperaDownloadDestination != null) {
				destinationLocation = asperaDownloadDestination.getDestinationLocation();
			} else if (boxDownloadDestination != null) {
				destinationLocation = boxDownloadDestination.getDestinationLocation();
			}
			downloadItem.setDestinationLocation(destinationLocation);
			downloadItem.setMessage(e.getMessage());
		}

		return downloadItem;
	}

	/**
	 * Calculate a Globus download destination path for a collection entry under a
	 * collection.
	 *
	 * @param collectionDestination                 The Globus collection
	 *                                              destination.
	 * @param collectionListingEntryPath            The entry path under the
	 *                                              collection to calculate the
	 *                                              destination location for.
	 * @param appendPathToDownloadDestination       If true, the absolute object
	 *                                              path will be used in the
	 *                                              destination path.
	 * @param appendCollectionToDownloadDestination If true, the collection name
	 *                                              containing the data object path
	 *                                              will be used in the destination
	 *                                              path.
	 * @param subCollectionDestination              If true,calculate download
	 *                                              destination for a
	 *                                              sub-collection.
	 * @param retryDestinationLocation              (Optional) A retry destination
	 *                                              location - download retry is
	 *                                              always attempted into the
	 *                                              original calculated download
	 *                                              destination.
	 * @return A calculated destination location.
	 */
	private HpcGlobusDownloadDestination calculateGlobusDownloadDestination(
			HpcGlobusDownloadDestination collectionDestination, String collectionListingEntryPath,
			boolean appendPathToDownloadDestination, boolean appendCollectionNameToDownloadDestination,
			boolean subCollectionDestination, HpcFileLocation retryDestinationLocation) {
		if (collectionDestination == null) {
			return null;
		}

		HpcGlobusDownloadDestination calcGlobusDestination = new HpcGlobusDownloadDestination();
		calcGlobusDestination.setDestinationLocation(retryDestinationLocation != null ? retryDestinationLocation
				: calculateDownloadDestinationLocation(collectionDestination.getDestinationLocation(),
						collectionListingEntryPath, appendPathToDownloadDestination,
						appendCollectionNameToDownloadDestination, subCollectionDestination));
		calcGlobusDestination.setDestinationOverwrite(collectionDestination.getDestinationOverwrite());

		return calcGlobusDestination;
	}

	/**
	 * Calculate a S3 download destination path for a collection entry under a
	 * collection.
	 *
	 * @param collectionDestination                 The S3 collection destination.
	 * @param collectionListingEntryPath            The entry path under the
	 *                                              collection to calculate the
	 *                                              destination location for.
	 * @param appendPathToDownloadDestination       If true, the absolute object
	 *                                              path will be used in the
	 *                                              destination path.
	 * @param appendCollectionToDownloadDestination If true, the collection name
	 *                                              containing the data object path
	 *                                              will be used in the destination
	 *                                              path.
	 * @param subCollectionDestination              If true,calculate download
	 *                                              destination for a
	 *                                              sub-collection.
	 * @param retryDestinationLocation              (Optional) A retry destination
	 *                                              location - download retry is
	 *                                              always attempted into the
	 *                                              original calculated download
	 *                                              destination.
	 * 
	 * @return A calculated destination location.
	 */
	private HpcS3DownloadDestination calculateS3DownloadDestination(HpcS3DownloadDestination collectionDestination,
			String collectionListingEntryPath, boolean appendPathToDownloadDestination,
			boolean appendCollectionNameToDownloadDestination, boolean subCollectionDestination,
			HpcFileLocation retryDestinationLocation) {
		if (collectionDestination == null) {
			return null;
		}

		HpcS3DownloadDestination calcS3Destination = new HpcS3DownloadDestination();
		calcS3Destination.setDestinationLocation(retryDestinationLocation != null ? retryDestinationLocation
				: calculateDownloadDestinationLocation(collectionDestination.getDestinationLocation(),
						collectionListingEntryPath, appendPathToDownloadDestination,
						appendCollectionNameToDownloadDestination, subCollectionDestination));
		calcS3Destination.setAccount(collectionDestination.getAccount());

		return calcS3Destination;
	}

	/**
	 * Calculate a Google Drive download destination path for a collection entry
	 * under a collection.
	 *
	 * @param collectionDestination                 The Google Drive collection
	 *                                              destination.
	 * @param collectionListingEntryPath            The entry path under the
	 *                                              collection to calculate the
	 *                                              destination location for.
	 * @param appendPathToDownloadDestination       If true, the absolute object
	 *                                              path will be used in the
	 *                                              destination path.
	 * @param appendCollectionToDownloadDestination If true, the collection name
	 *                                              containing the data object path
	 *                                              will be used in the destination
	 *                                              path.
	 * @param subCollectionDestination              If true,calculate download
	 *                                              destination for a
	 *                                              sub-collection.
	 * @param retryDestinationLocation              (Optional) A retry destination
	 *                                              location - download retry is
	 *                                              always attempted into the
	 *                                              original calculated download
	 *                                              destination.
	 * 
	 * @return A calculated destination location.
	 */
	private HpcGoogleDownloadDestination calculateGoogleDriveDownloadDestination(
			HpcGoogleDownloadDestination collectionDestination, String collectionListingEntryPath,
			boolean appendPathToDownloadDestination, boolean appendCollectionNameToDownloadDestination,
			boolean subCollectionDestination, HpcFileLocation retryDestinationLocation) {
		if (collectionDestination == null) {
			return null;
		}

		HpcGoogleDownloadDestination calcGoogleDriveDestination = new HpcGoogleDownloadDestination();
		calcGoogleDriveDestination.setDestinationLocation(retryDestinationLocation != null ? retryDestinationLocation
				: calculateDownloadDestinationLocation(collectionDestination.getDestinationLocation(),
						collectionListingEntryPath, appendPathToDownloadDestination,
						appendCollectionNameToDownloadDestination, subCollectionDestination));
		calcGoogleDriveDestination.setAccessToken(collectionDestination.getAccessToken());

		return calcGoogleDriveDestination;
	}

	/**
	 * Calculate a Google Cloud Storage download destination path for a collection
	 * entry under a collection.
	 *
	 * @param collectionDestination                 The Google Cloud Storage
	 *                                              collection destination.
	 * @param collectionListingEntryPath            The entry path under the
	 *                                              collection to calculate the
	 *                                              destination location for.
	 * @param appendPathToDownloadDestination       If true, the absolute object
	 *                                              path will be used in the
	 *                                              destination path, otherwise just
	 *                                              the object name will be used. If
	 *                                              null - not used.
	 * @param appendCollectionToDownloadDestination If true, the collection name
	 *                                              containing the data object path
	 *                                              will be used in the destination
	 *                                              path, otherwise just the object
	 *                                              name will be used. If null - not
	 *                                              used.
	 * @param retryDestinationLocation              (Optional) A retry destination
	 *                                              location - download retry is
	 *                                              always attempted into the
	 *                                              original calculated download
	 *                                              destination.
	 * 
	 * @return A calculated destination location.
	 */
	private HpcGoogleDownloadDestination calculateGoogleCloudStorageDownloadDestination(
			HpcGoogleDownloadDestination collectionDestination, String collectionListingEntryPath,
			boolean appendPathToDownloadDestination, boolean appendCollectionNameToDownloadDestination,
			boolean subCollectionDestination, HpcFileLocation retryDestinationLocation) {
		if (collectionDestination == null) {
			return null;
		}

		HpcGoogleDownloadDestination calcGoogleCloudStorageDestination = new HpcGoogleDownloadDestination();
		calcGoogleCloudStorageDestination
				.setDestinationLocation(retryDestinationLocation != null ? retryDestinationLocation
						: calculateDownloadDestinationLocation(collectionDestination.getDestinationLocation(),
								collectionListingEntryPath, appendPathToDownloadDestination,
								appendCollectionNameToDownloadDestination, subCollectionDestination));
		calcGoogleCloudStorageDestination.setAccessToken(collectionDestination.getAccessToken());

		return calcGoogleCloudStorageDestination;
	}

	/**
	 * Calculate an Aspera download destination path for a collection entry under a
	 * collection.
	 *
	 * @param collectionDestination                 The Aspera collection
	 *                                              destination.
	 * @param collectionListingEntryPath            The entry path under the
	 *                                              collection to calculate the
	 *                                              destination location for.
	 * @param appendPathToDownloadDestination       If true, the absolute object
	 *                                              path will be used in the
	 *                                              destination path.
	 * @param appendCollectionToDownloadDestination If true, the collection name
	 *                                              containing the data object path
	 *                                              will be used in the destination
	 *                                              path.
	 * @param subCollectionDestination              If true,calculate download
	 *                                              destination for a
	 *                                              sub-collection.
	 * @param retryDestinationLocation              (Optional) A retry destination
	 *                                              location - download retry is
	 *                                              always attempted into the
	 *                                              original calculated download
	 *                                              destination.
	 * 
	 * @return A calculated destination location.
	 */
	private HpcAsperaDownloadDestination calculateAsperaDownloadDestination(
			HpcAsperaDownloadDestination collectionDestination, String collectionListingEntryPath,
			boolean appendPathToDownloadDestination, boolean appendCollectionNameToDownloadDestination,
			boolean subCollectionDestination, HpcFileLocation retryDestinationLocation) {
		if (collectionDestination == null) {
			return null;
		}

		HpcAsperaDownloadDestination calcAsperaDestination = new HpcAsperaDownloadDestination();
		calcAsperaDestination.setDestinationLocation(retryDestinationLocation != null ? retryDestinationLocation
				: calculateDownloadDestinationLocation(collectionDestination.getDestinationLocation(),
						collectionListingEntryPath, appendPathToDownloadDestination,
						appendCollectionNameToDownloadDestination, subCollectionDestination));
		calcAsperaDestination.setAccount(collectionDestination.getAccount());

		return calcAsperaDestination;
	}

	/**
	 * Calculate a Box download destination path for a collection entry under a
	 * collection.
	 *
	 * @param collectionDestination                 The Box collection destination.
	 * @param collectionListingEntryPath            The entry path under the
	 *                                              collection to calculate the
	 *                                              destination location for.
	 * @param appendPathToDownloadDestination       If true, the absolute object
	 *                                              path will be used in the
	 *                                              destination path.
	 * @param appendCollectionToDownloadDestination If true, the collection name
	 *                                              containing the data object path
	 *                                              will be used in the destination
	 *                                              path.
	 * @param subCollectionDestination              If true,calculate download
	 *                                              destination for a
	 *                                              sub-collection.
	 * @param retryDestinationLocation              (Optional) A retry destination
	 *                                              location - download retry is
	 *                                              always attempted into the
	 *                                              original calculated download
	 *                                              destination.
	 * 
	 * @return A calculated destination location.
	 */
	private HpcBoxDownloadDestination calculateBoxDownloadDestination(HpcBoxDownloadDestination collectionDestination,
			String collectionListingEntryPath, boolean appendPathToDownloadDestination,
			boolean appendCollectionNameToDownloadDestination, boolean subCollectionDestination,
			HpcFileLocation retryDestinationLocation) {
		if (collectionDestination == null) {
			return null;
		}

		HpcBoxDownloadDestination calcBoxDestination = new HpcBoxDownloadDestination();
		calcBoxDestination.setDestinationLocation(retryDestinationLocation != null ? retryDestinationLocation
				: calculateDownloadDestinationLocation(collectionDestination.getDestinationLocation(),
						collectionListingEntryPath, appendPathToDownloadDestination,
						appendCollectionNameToDownloadDestination, subCollectionDestination));
		calcBoxDestination.setAccessToken(collectionDestination.getAccessToken());
		calcBoxDestination.setRefreshToken(collectionDestination.getRefreshToken());

		return calcBoxDestination;
	}

	/**
	 * Calculate a download destination location.
	 *
	 * @param destinationLocation                   The download destination
	 *                                              location.
	 * @param collectionListingEntryPath            The entry path under the
	 *                                              collection to calculate the
	 *                                              destination location for.
	 * @param appendPathToDownloadDestination       If true, the absolute object
	 *                                              path will be used in the
	 *                                              destination path.
	 * @param appendCollectionToDownloadDestination If true, the collection name
	 *                                              containing the data object path
	 *                                              will be used in the destination
	 *                                              path.
	 * @param subCollectionDestination              If true,calculate download
	 *                                              destination for a
	 *                                              sub-collection.
	 * @return A calculated destination location.
	 */
	private HpcFileLocation calculateDownloadDestinationLocation(HpcFileLocation destinationLocation,
			String collectionListingEntryPath, boolean appendPathToDownloadDestination,
			boolean appendCollectionNameToDownloadDestination, boolean subCollectionDestination) {
		HpcFileLocation calcDestinationLocation = new HpcFileLocation();
		calcDestinationLocation.setFileContainerId(destinationLocation.getFileContainerId());
		String fileId = destinationLocation.getFileId();

		if (subCollectionDestination) {
			if (!appendPathToDownloadDestination && !appendCollectionNameToDownloadDestination) {
				// For sub-collection destination calculation w/o appending absolute
				// path or containing collection. Append just the sub-collection name to the
				// calculated destination.
				fileId = fileId + collectionListingEntryPath.substring(collectionListingEntryPath.lastIndexOf('/'));

			} else if (appendCollectionNameToDownloadDestination) {
				// Append the collection name + file name to the to the calculated destination.
				String collectionName = collectionListingEntryPath
						.substring(collectionListingEntryPath.lastIndexOf('/'));
				String topCollectionPath = collectionListingEntryPath.substring(0,
						collectionListingEntryPath.lastIndexOf('/'));
				String topCollectionName = topCollectionPath.substring(topCollectionPath.lastIndexOf('/'));

				fileId = fileId + topCollectionName + collectionName;
			}

		} else if (appendPathToDownloadDestination) {
			// Append the absolute file path to the calculated destination
			fileId = fileId + collectionListingEntryPath;

		} else if (appendCollectionNameToDownloadDestination) {
			// Append the collection name + file name to the to the calculated destination.
			String fileName = collectionListingEntryPath.substring(collectionListingEntryPath.lastIndexOf('/'));
			String collectionPath = collectionListingEntryPath.substring(0,
					collectionListingEntryPath.lastIndexOf('/'));
			String collectionName = collectionPath.substring(collectionPath.lastIndexOf('/'));

			fileId = fileId + collectionName + fileName;

		} else if (!appendPathToDownloadDestination && !appendCollectionNameToDownloadDestination) {
			// For data object destination calculation w/o any 'append indicators' set,
			// append just the file name.
			fileId = fileId + collectionListingEntryPath.substring(collectionListingEntryPath.lastIndexOf('/'));
		}

		calcDestinationLocation.setFileId(fileId);

		return calcDestinationLocation;
	}

	/**
	 * Complete a collection download task. Determine if the collection download was
	 * successful. It is successful if and only if all items (data objects under the
	 * collection) were completed successfully.
	 * 
	 * @param downloadTask The download task to complete.
	 * @throws HpcException on service failure.
	 */
	private void completeCollectionDownloadTask(HpcCollectionDownloadTask downloadTask) throws HpcException {

		// The collection download task finished. Determine if the collection download
		// was successful.
		// It is successful if and only if all items (data objects under the collection)
		// were completed successfully.
		int completedItemsCount = 0;
		int canceledItemsCount = 0;
		for (HpcCollectionDownloadTaskItem downloadItem : downloadTask.getItems()) {
			if (downloadItem.getResult().equals(HpcDownloadResult.COMPLETED)) {
				completedItemsCount++;
			} else if (downloadItem.getResult().equals(HpcDownloadResult.CANCELED)) {
				canceledItemsCount++;
			}
		}

		// Determine the collection download result.
		int itemsCount = downloadTask.getItems().size();
		HpcDownloadResult result = null;
		String message = null;

		if (canceledItemsCount > 0
				|| dataTransferService.getCollectionDownloadTaskCancellationRequested(downloadTask.getId())) {
			result = HpcDownloadResult.CANCELED;
			message = "Download request canceled. " + completedItemsCount + " items downloaded successfully out of "
					+ itemsCount;
		} else if (completedItemsCount == itemsCount) {
			result = HpcDownloadResult.COMPLETED;
		} else {
			result = HpcDownloadResult.FAILED;
			message = completedItemsCount + " items downloaded successfully out of " + itemsCount;
		}

		completeCollectionDownloadTask(downloadTask, result, message);
	}

	/**
	 * Complete a collection download task. 1. Update task info in DB with results
	 * info. 2. Send an event.
	 *
	 * @param downloadTask The download task to complete.
	 * @param result       The result of the task (completed, failed or canceled).
	 * @param message      (Optional) If the task failed, a message describing the
	 *                     failure.
	 * @throws HpcException on service failure.
	 */
	private void completeCollectionDownloadTask(HpcCollectionDownloadTask downloadTask, HpcDownloadResult result,
			String message) throws HpcException {
		Calendar completed = Calendar.getInstance();
		dataTransferService.completeCollectionDownloadTask(downloadTask, result, message, completed);

		// Set the payload with either the collection path or the list of data object
		// paths.
		String path = "";
		if (downloadTask.getType().equals(HpcDownloadTaskType.COLLECTION)) {
			path = downloadTask.getPath();
		} else if (downloadTask.getType().equals(HpcDownloadTaskType.DATA_OBJECT_LIST)) {
			path = StringUtils.join(downloadTask.getDataObjectPaths(), ", ");
		} else if (downloadTask.getType().equals(HpcDownloadTaskType.COLLECTION_LIST)) {
			path = StringUtils.join(downloadTask.getCollectionPaths(), ", ");
		}

		// Send download completed/failed event.
		HpcFileLocation destinationLocation = null;
		HpcDataTransferType dataTransferType = null;
		if (downloadTask.getS3DownloadDestination() != null) {
			destinationLocation = downloadTask.getS3DownloadDestination().getDestinationLocation();
			dataTransferType = HpcDataTransferType.S_3;
		} else if (downloadTask.getGlobusDownloadDestination() != null) {
			destinationLocation = downloadTask.getGlobusDownloadDestination().getDestinationLocation();
			dataTransferType = HpcDataTransferType.GLOBUS;
		} else if (downloadTask.getGoogleDriveDownloadDestination() != null) {
			destinationLocation = downloadTask.getGoogleDriveDownloadDestination().getDestinationLocation();
			dataTransferType = HpcDataTransferType.GOOGLE_DRIVE;
		} else if (downloadTask.getGoogleCloudStorageDownloadDestination() != null) {
			destinationLocation = downloadTask.getGoogleCloudStorageDownloadDestination().getDestinationLocation();
			dataTransferType = HpcDataTransferType.GOOGLE_CLOUD_STORAGE;
		} else if (downloadTask.getAsperaDownloadDestination() != null) {
			destinationLocation = downloadTask.getAsperaDownloadDestination().getDestinationLocation();
			dataTransferType = HpcDataTransferType.ASPERA;
		}

		addDataTransferDownloadEvent(downloadTask.getUserId(), path, downloadTask.getType(), downloadTask.getId(),
				dataTransferType, downloadTask.getConfigurationId(), result, message, destinationLocation, completed,
				dataTransferType);

		logger.info("collection download task: [taskId={}] - completed as {} [{}]", downloadTask.getId(),
				result.value(), downloadTask.getType().value());

	}

	/**
	 * Clear the in-process indicator of a collection download task that was not
	 * processed, so a later run can retry it. A failure is logged rather than
	 * raised.
	 *
	 * @param taskId The collection download task ID.
	 */
	private void clearCollectionDownloadTaskInProcess(String taskId) {
		try {
			dataTransferService.setCollectionDownloadTaskInProgress(taskId, false);

		} catch (HpcException | RuntimeException e) {
			logger.error("collection download task: [taskId={}] - Failed to clear in-process indicator", taskId, e);
		}
	}

	/**
	 * Reset a collection download task that failed to complete, so a later run can
	 * retry it. Data object downloads that got started for it are canceled first. A
	 * failure is logged rather than raised, and leaves the task in-process (it is
	 * reset on the next restart), so it is not retried while downloads may be active.
	 *
	 * @param taskId The collection download task ID.
	 */
	private void resetCollectionDownloadTaskInProcess(String taskId) {
		try {
			dataTransferService.resetCollectionDownloadTaskInProgress(taskId);

		} catch (HpcException | RuntimeException e) {
			logger.error("collection download task: [taskId={}] - Failed to reset in-process indicator", taskId, e);
		}
	}

	/**
	 * Complete a data object download task that is in-progress (Globus transfer is
	 * in-progress). 1. Check the status of Globus transfer. 2. If completed
	 * (completed or failed), record the result.
	 *
	 * @param downloadTask The download task to complete.
	 * @throws HpcException on service failure.
	 */
	private void completeInProgressDataObjectDownloadTask(HpcDataObjectDownloadTask downloadTask) throws HpcException {
		if (!downloadTask.getDataTransferType().equals(HpcDataTransferType.GLOBUS)) {
			// Checking transfer status is done for active Globus downloads only.
			logger.info("download task: [taskId={}] - still in-progress [transfer-type={}, destination-type={}]",
					downloadTask.getId(), downloadTask.getDataTransferType(), downloadTask.getDestinationType());
			return;
		}

		// Get the data transfer download status.
		HpcDataTransferDownloadReport dataTransferDownloadReport = dataTransferService.getDataTransferDownloadStatus(
				downloadTask.getDataTransferType(), downloadTask.getDataTransferRequestId(),
				downloadTask.getConfigurationId(), downloadTask.getS3ArchiveConfigurationId(), false,
				"download task: [taskId=" + downloadTask.getId() + "] - ");

		// Check the status of the data transfer.
		HpcDataTransferDownloadStatus dataTransferDownloadStatus = dataTransferDownloadReport.getStatus();
		if (!dataTransferDownloadStatus.equals(HpcDataTransferDownloadStatus.IN_PROGRESS)) {
			// This download task is no longer in-progress - complete it.

			// Determine the download result.
			HpcDownloadResult result = null;
			if (dataTransferDownloadStatus.equals(HpcDataTransferDownloadStatus.COMPLETED)) {
				result = HpcDownloadResult.COMPLETED;
			} else {
				if (Boolean.TRUE.equals(dataTransferDownloadReport.getPermissionDenied())) {
					result = HpcDownloadResult.FAILED_PERMISSION_DENIED;
				} else {
					result = HpcDownloadResult.FAILED;
				}
			}

			String message = result.equals(HpcDownloadResult.COMPLETED) ? null
					: downloadTask.getDataTransferType() + " transfer failed ["
							+ dataTransferDownloadReport.getMessage() + "].";
			Calendar completed = Calendar.getInstance();
			dataTransferService.completeDataObjectDownloadTask(downloadTask, result, message, completed,
					dataTransferDownloadReport.getBytesTransferred());

			// Send a download completion event (if requested to).
			if (downloadTask.getCompletionEvent()) {
				addDataTransferDownloadEvent(downloadTask.getUserId(), downloadTask.getPath(),
						HpcDownloadTaskType.DATA_OBJECT, downloadTask.getId(), downloadTask.getDataTransferType(),
						downloadTask.getConfigurationId(), result, message,
						downloadTask.getGlobusDownloadDestination().getDestinationLocation(), completed,
						downloadTask.getDestinationType());
			}
		} else {
			// Download is still in progress. Update the progress (percent complete).
			dataTransferService.updateDataObjectDownloadTask(downloadTask,
					dataTransferDownloadReport.getBytesTransferred());

			logger.info(
					"download task: [taskId={}] - still in-progress. bytesTransferred: {} [transfer-type={}, destination-type={}]",
					downloadTask.getId(), dataTransferDownloadReport.getBytesTransferred(),
					downloadTask.getDataTransferType(), downloadTask.getDestinationType());
		}
	}

	/**
	 * Complete a data object download task that got canceled.
	 * 
	 * @param downloadTask The download task to complete.
	 * @throws HpcException on service failure.
	 */
	private void completeCanceledDataObjectDownloadTask(HpcDataObjectDownloadTask downloadTask) throws HpcException {
		Calendar completed = Calendar.getInstance();
		dataTransferService.completeDataObjectDownloadTask(downloadTask, HpcDownloadResult.CANCELED, null, completed,
				0);

		// Send a download completion event (if requested to).
		if (downloadTask.getCompletionEvent()) {
			addDataTransferDownloadEvent(downloadTask.getUserId(), downloadTask.getPath(),
					HpcDownloadTaskType.DATA_OBJECT, downloadTask.getId(), downloadTask.getDataTransferType(),
					downloadTask.getConfigurationId(), HpcDownloadResult.CANCELED, null,
					downloadTask.getGlobusDownloadDestination().getDestinationLocation(), completed,
					downloadTask.getDestinationType());
		}
	}

    /**
     * Process internal collection download task.
     *
     * @param downloadTask The internal collection download task to process.
	 * @param collectionDownloadBreaker The breaker to control the download process.
	 * @param excludedPaths The set of paths to exclude from the download.
     * @return A list of download task items for the data objects in the collection.
     * @throws HpcException on service failure.
     */
    private List<HpcCollectionDownloadTaskItem> processInternalDownloadTask(HpcCollectionDownloadTask downloadTask, HpcCollectionDownloadBreaker collectionDownloadBreaker, Set<String> excludedPaths) throws HpcException {
        // Process the internal collection download task and return the list of download task items.
		logger.info("Process Internal collection download task: [taskId={}] - started processing [{}]",
					downloadTask.getId(), downloadTask.getType());

		List<HpcCollectionDownloadTaskItem> downloadItems = new ArrayList<>();

		// Implement the logic to process the internal download task here.
		if (downloadTask.getType().equals(HpcDownloadTaskType.COLLECTION)) {
			// Get the System generated metadata.
			HpcSystemGeneratedMetadata metadata = metadataService
					.getCollectionSystemGeneratedMetadata(downloadTask.getPath());

			// Get the collection to be downloaded.
			HpcCollection collection = dataManagementService
					.getFullCollection(downloadTask.getPath(), metadata.getLinkSourcePath());
			if (collection == null) {
				throw new HpcException("Collection not found", HpcErrorType.INVALID_REQUEST_INPUT);
			}

			// Download all files under this collection.
			downloadItems = downloadCollection(collection,
					downloadTask.getGlobusDownloadDestination(),
					downloadTask.getS3DownloadDestination(),
					downloadTask.getGoogleDriveDownloadDestination(),
					downloadTask.getGoogleCloudStorageDownloadDestination(),
					downloadTask.getAsperaDownloadDestination(),
					downloadTask.getBoxDownloadDestination(),
					downloadTask.getAppendPathToDownloadDestination(),
					downloadTask.getAppendCollectionNameToDownloadDestination(),
					downloadTask.getUserId(), collectionDownloadBreaker, downloadTask.getId(),
					excludedPaths);

		} else if (downloadTask.getType().equals(HpcDownloadTaskType.DATA_OBJECT_LIST)) {
			downloadItems = downloadDataObjects(downloadTask.getDataObjectPaths(),
					downloadTask.getGlobusDownloadDestination(),
					downloadTask.getS3DownloadDestination(),
					downloadTask.getGoogleDriveDownloadDestination(),
					downloadTask.getGoogleCloudStorageDownloadDestination(),
					downloadTask.getAsperaDownloadDestination(),
					downloadTask.getBoxDownloadDestination(),
					downloadTask.getAppendPathToDownloadDestination(),
					downloadTask.getAppendCollectionNameToDownloadDestination(),
					downloadTask.getUserId(), downloadTask.getId());

		} else if (downloadTask.getType().equals(HpcDownloadTaskType.COLLECTION_LIST)) {
			downloadItems = new ArrayList<>();
			for (String path : downloadTask.getCollectionPaths()) {
				// Get the System generated metadata.
				HpcSystemGeneratedMetadata metadata = metadataService
						.getCollectionSystemGeneratedMetadata(path);

				HpcCollection collection = dataManagementService.getFullCollection(path,
						metadata.getLinkSourcePath());
				if (collection == null) {
					throw new HpcException("Collection not found",
							HpcErrorType.INVALID_REQUEST_INPUT);
				}

				// Get a list of download items for this collection
				List<HpcCollectionDownloadTaskItem> items = downloadCollection(collection,
						downloadTask.getGlobusDownloadDestination(),
						downloadTask.getS3DownloadDestination(),
						downloadTask.getGoogleDriveDownloadDestination(),
						downloadTask.getGoogleCloudStorageDownloadDestination(),
						downloadTask.getAsperaDownloadDestination(),
						downloadTask.getBoxDownloadDestination(),
						downloadTask.getAppendPathToDownloadDestination(),
						downloadTask.getAppendCollectionNameToDownloadDestination(),
						downloadTask.getUserId(), collectionDownloadBreaker, downloadTask.getId(),
						excludedPaths);

				// Update the collection path on the items.
				items.forEach(item -> item.setCollectionPath(path));

				downloadItems.addAll(items);
			}
		}
		return downloadItems;
	}

	/**
	 * Process an external collection download task.
	 *
	 * @param downloadTask The download task for a collection, collection list or dataObject list to process.
	 * @return A list of download task items for the data objects in the collection/collection list.
	 * @throws HpcException on service failure.
	 */
	private List<HpcCollectionDownloadTaskItem> processExternalDownloadTask(HpcCollectionDownloadTask downloadTask)
			throws HpcException {
		logger.info("Process External collection/list download task: [taskId={}] - started processing [{}]",
				downloadTask.getId(), downloadTask.getType());

		List<HpcCollectionDownloadTaskItem> downloadItems = new ArrayList<>();
		if (HpcDownloadTaskType.COLLECTION.equals(downloadTask.getType())) {
			HpcBulkDataObjectRegistrationResponseDTO registrationResponseDTO = dataManagementBusService
					.getCollectionFilesFromExternalSource(downloadTask.getPath(), downloadTask.getUserId());
			if (registrationResponseDTO != null && registrationResponseDTO.getDataObjectRegistrationItems() != null
					&& !registrationResponseDTO.getDataObjectRegistrationItems().isEmpty()) {
				for (HpcDataObjectRegistrationItemDTO item : registrationResponseDTO.getDataObjectRegistrationItems()) {
					HpcCollectionDownloadTaskItem downloadItem = downloadDataObject(item.getPath(),
							downloadTask.getGlobusDownloadDestination(), downloadTask.getS3DownloadDestination(),
							downloadTask.getGoogleDriveDownloadDestination(),
							downloadTask.getGoogleCloudStorageDownloadDestination(),
							downloadTask.getAsperaDownloadDestination(), downloadTask.getBoxDownloadDestination(),
							downloadTask.getAppendPathToDownloadDestination(),
							downloadTask.getAppendCollectionNameToDownloadDestination(), downloadTask.getUserId(), null,
							downloadTask.getId(), downloadTask.getExternalArchiveFlag());
					downloadItems.add(downloadItem);
				}
			}
		} else if (HpcDownloadTaskType.COLLECTION_LIST.equals(downloadTask.getType())) {
			Map<String, List<HpcDataObjectRegistrationItemDTO>> collectionPathToItemsMap = new HashMap<>();
			for (String collectionPath : downloadTask.getCollectionPaths()) {
				HpcBulkDataObjectRegistrationResponseDTO registrationResponseDTO = null;
					registrationResponseDTO = dataManagementBusService
							.getCollectionFilesFromExternalSource(collectionPath, downloadTask.getUserId());
					collectionPathToItemsMap.put(collectionPath, registrationResponseDTO.getDataObjectRegistrationItems());
			}
			for (String collectionPath : collectionPathToItemsMap.keySet()) {
				List<HpcCollectionDownloadTaskItem> items = new ArrayList<>();
				for (HpcDataObjectRegistrationItemDTO item : collectionPathToItemsMap.get(collectionPath)) {
					HpcCollectionDownloadTaskItem downloadItem = downloadDataObject(item.getPath(),
							downloadTask.getGlobusDownloadDestination(), downloadTask.getS3DownloadDestination(),
							downloadTask.getGoogleDriveDownloadDestination(),
							downloadTask.getGoogleCloudStorageDownloadDestination(),
							downloadTask.getAsperaDownloadDestination(), downloadTask.getBoxDownloadDestination(),
							downloadTask.getAppendPathToDownloadDestination(),
							downloadTask.getAppendCollectionNameToDownloadDestination(), downloadTask.getUserId(), null,
							downloadTask.getId(), downloadTask.getExternalArchiveFlag());
					items.add(downloadItem);
				}
				// Update the collection path on the items.
				items.forEach(item -> item.setCollectionPath(collectionPath));
				downloadItems.addAll(items);
			}
			/*for (String collectionPath : downloadTask.getCollectionPaths()) {
				HpcBulkDataObjectRegistrationResponseDTO registrationResponseDTO = dataManagementBusService
					.getCollectionFilesFromExternalSource(collectionPath, downloadTask.getUserId());
				List<HpcCollectionDownloadTaskItem> items = new ArrayList<>();
				if (registrationResponseDTO != null && registrationResponseDTO.getDataObjectRegistrationItems() != null
					&& !registrationResponseDTO.getDataObjectRegistrationItems().isEmpty()) {
					for (HpcDataObjectRegistrationItemDTO item : registrationResponseDTO.getDataObjectRegistrationItems()) {
						HpcCollectionDownloadTaskItem downloadItem = downloadDataObject(item.getPath(),
								downloadTask.getGlobusDownloadDestination(), downloadTask.getS3DownloadDestination(),
								downloadTask.getGoogleDriveDownloadDestination(),
								downloadTask.getGoogleCloudStorageDownloadDestination(),
								downloadTask.getAsperaDownloadDestination(), downloadTask.getBoxDownloadDestination(),
								downloadTask.getAppendPathToDownloadDestination(),
								downloadTask.getAppendCollectionNameToDownloadDestination(), downloadTask.getUserId(), null,
								downloadTask.getId(), downloadTask.getExternalArchiveFlag());
						items.add(downloadItem);
					}
					// Update the collection path on the items.
					items.forEach(item -> item.setCollectionPath(collectionPath));
					downloadItems.addAll(items);
				}
			}*/
		} else if (HpcDownloadTaskType.DATA_OBJECT_LIST.equals(downloadTask.getType())) {
			for (String item : downloadTask.getDataObjectPaths()) {
				HpcCollectionDownloadTaskItem downloadItem = downloadDataObject(item,
						downloadTask.getGlobusDownloadDestination(), downloadTask.getS3DownloadDestination(),
						downloadTask.getGoogleDriveDownloadDestination(),
						downloadTask.getGoogleCloudStorageDownloadDestination(),
						downloadTask.getAsperaDownloadDestination(), downloadTask.getBoxDownloadDestination(),
						downloadTask.getAppendPathToDownloadDestination(),
						downloadTask.getAppendCollectionNameToDownloadDestination(), downloadTask.getUserId(), null,
						downloadTask.getId(), downloadTask.getExternalArchiveFlag());
				downloadItems.add(downloadItem);
			}
		}
		return downloadItems;
	}

	private HpcCollectionDownloadTaskItem downloadExternalCollectionDataObject(String collectionPath,
			HpcDataObjectRegistrationItemDTO item, HpcCollectionDownloadTask downloadTask) throws HpcException {
		HpcGlobusDownloadDestination globusDownloadDestination = downloadTask.getGlobusDownloadDestination();
		HpcS3DownloadDestination s3DownloadDestination = downloadTask.getS3DownloadDestination();
		HpcGoogleDownloadDestination googleDriveDownloadDestination = downloadTask.getGoogleDriveDownloadDestination();
		HpcGoogleDownloadDestination googleCloudStorageDownloadDestination =
				downloadTask.getGoogleCloudStorageDownloadDestination();
		HpcAsperaDownloadDestination asperaDownloadDestination = downloadTask.getAsperaDownloadDestination();
		HpcBoxDownloadDestination boxDownloadDestination = downloadTask.getBoxDownloadDestination();
		boolean appendPathToDownloadDestination = downloadTask.getAppendPathToDownloadDestination();
		boolean appendCollectionNameToDownloadDestination =
				downloadTask.getAppendCollectionNameToDownloadDestination();

		if (!appendPathToDownloadDestination && !appendCollectionNameToDownloadDestination) {
			String relativeDirectoryPath = getRelativeExternalCollectionDirectory(collectionPath, item.getPath());
			if (!relativeDirectoryPath.isEmpty()) {
				globusDownloadDestination = calculateGlobusDownloadDestination(globusDownloadDestination,
						relativeDirectoryPath, true, false, false, null);
				s3DownloadDestination = calculateS3DownloadDestination(s3DownloadDestination,
						relativeDirectoryPath, true, false, false, null);
				googleDriveDownloadDestination = calculateGoogleDriveDownloadDestination(
						googleDriveDownloadDestination, relativeDirectoryPath, true, false, false, null);
				googleCloudStorageDownloadDestination = calculateGoogleCloudStorageDownloadDestination(
						googleCloudStorageDownloadDestination, relativeDirectoryPath, true, false, false, null);
				asperaDownloadDestination = calculateAsperaDownloadDestination(asperaDownloadDestination,
						relativeDirectoryPath, true, false, false, null);
				boxDownloadDestination = calculateBoxDownloadDestination(boxDownloadDestination,
						relativeDirectoryPath, true, false, false, null);
			}
		}

		return downloadDataObject(item.getPath(), globusDownloadDestination, s3DownloadDestination,
				googleDriveDownloadDestination, googleCloudStorageDownloadDestination, asperaDownloadDestination,
				boxDownloadDestination, appendPathToDownloadDestination,
				appendCollectionNameToDownloadDestination, downloadTask.getUserId(), null, downloadTask.getId(),
				downloadTask.getExternalArchiveFlag());
	}

	private String getRelativeExternalCollectionDirectory(String collectionPath, String filePath)
			throws HpcException {
		String collectionPrefix = StringUtils.stripEnd(collectionPath, "/") + "/";
		if (!filePath.startsWith(collectionPrefix)) {
			throw new HpcException("External data object path is not under collection path: " + filePath,
					HpcErrorType.INVALID_REQUEST_INPUT);
		}

		String relativeFilePath = filePath.substring(collectionPrefix.length());
		int lastSeparator = relativeFilePath.lastIndexOf('/');
		return lastSeparator < 0 ? "" : "/" + relativeFilePath.substring(0, lastSeparator);
	}

	/**
	 * Set the file container name.
	 *
	 * @param dataTransferType The data transfer type.
	 * @param configurationId  The data management configuration ID.
	 * @param fileLocation     The file location.
	 */
	private void setFileContainerName(HpcDataTransferType dataTransferType, String configurationId,
			HpcFileLocation fileLocation) {
		if (fileLocation == null) {
			return;
		}

		try {
			// Get the file container ID name.
			fileLocation.setFileContainerName(dataTransferService.getFileContainerName(dataTransferType,
					configurationId, fileLocation.getFileContainerId()));

		} catch (HpcException e) {
			logger.error("Failed to get file container name: " + fileLocation.getFileContainerId(), e);
		}
	}

	/**
	 * Process a data object registration failure. 1. Delete object from iRODS. 2.
	 * Send an event 3. Record the result in the DB
	 *
	 * @param path    The data object path.
	 * @param message an error message.
	 */
	private void processDataObjectRegistrationFailure(String path, String message) {
		// Update the data transfer status. This is needed in case the actual deletion
		// failed.
		HpcSystemGeneratedMetadata systemGeneratedMetadata = null;
		try {
			metadataService.updateDataObjectSystemGeneratedMetadata(path, null, null, null,
					HpcDataTransferUploadStatus.FAILED, null, null, null, null, null, null, null, null, null);

			systemGeneratedMetadata = metadataService.getDataObjectSystemGeneratedMetadata(path);

		} catch (HpcException e) {
			logger.error("Failed to update system metadata: " + path, HpcErrorType.UNEXPECTED_ERROR, e);
		}

		// Delete the data object.
		try {
			dataManagementService.delete(path, true);

		} catch (HpcException e) {
			logger.error("Failed to delete data object: " + path, HpcErrorType.UNEXPECTED_ERROR, e);
		}

		// Send an an event if needed.
		if (systemGeneratedMetadata != null && systemGeneratedMetadata.getRegistrationEventRequired()) {
			addDataTransferUploadEvent(systemGeneratedMetadata.getRegistrarId(), path,
					systemGeneratedMetadata.getDataTransferStatus(), systemGeneratedMetadata.getSourceLocation(),
					systemGeneratedMetadata.getDataTransferCompleted(), systemGeneratedMetadata.getDataTransferType(),
					systemGeneratedMetadata.getConfigurationId(), systemGeneratedMetadata.getDataTransferType());
		}

		// Record a data object registration result.
		try {
			dataManagementService.addDataObjectRegistrationResult(path, systemGeneratedMetadata, false, message);

		} catch (HpcException e) {
			logger.error("Failed to record registration result: " + path, HpcErrorType.UNEXPECTED_ERROR, e);
		}
	}

	/**
	 * Register a data object.
	 *
	 * @param registrationItem The data object registration item (one in a list).
	 * @param userId           The registrar user-id.
	 */
	private void registerDataObject(HpcBulkDataObjectRegistrationItem registrationItem, String userId) {
		HpcDataObjectRegistrationRequest registrationRequest = registrationItem.getRequest();
		HpcDataObjectRegistrationTaskItem registrationTask = registrationItem.getTask();

		// Get the user name.
		HpcUser user = null;
		try {
			user = securityService.getUser(userId);
		} catch (HpcException e) {
			logger.error("Failed to get user: " + userId);
		}
		String userName = user != null ? user.getNciAccount().getFirstName() + " " + user.getNciAccount().getLastName()
				: "UNKNOWN";

		// Map request to a DTO.
		HpcDataObjectRegistrationRequestDTO registrationDTO = new HpcDataObjectRegistrationRequestDTO();
		registrationDTO.setCallerObjectId(registrationRequest.getCallerObjectId());
		registrationDTO.setS3ArchiveConfigurationId(registrationRequest.getS3ArchiveConfigurationId());
		registrationDTO.setCreateParentCollections(registrationRequest.getCreateParentCollections());
		registrationDTO.setGlobusUploadSource(registrationRequest.getGlobusUploadSource());
		registrationDTO.setS3UploadSource(registrationRequest.getS3UploadSource());
		registrationDTO.setGoogleDriveUploadSource(registrationRequest.getGoogleDriveUploadSource());
		registrationDTO.setGoogleCloudStorageUploadSource(registrationRequest.getGoogleCloudStorageUploadSource());
		registrationDTO.setFileSystemUploadSource(registrationRequest.getFileSystemUploadSource());
		registrationDTO.setArchiveLinkSource(registrationRequest.getArchiveLinkSource());
		registrationDTO.setLinkSourcePath(registrationRequest.getLinkSourcePath());
		registrationDTO.getMetadataEntries().addAll(registrationRequest.getMetadataEntries());
		registrationDTO
				.setParentCollectionsBulkMetadataEntries(registrationRequest.getParentCollectionsBulkMetadataEntries());

		try {
			// Determine the data management configuration to use based on the path.
			String configurationId = dataManagementService
					.findDataManagementConfigurationId(registrationTask.getPath());
			if (StringUtils.isEmpty(configurationId)) {
				throw new HpcException("Failed to determine data management configuration.",
						HpcErrorType.INVALID_REQUEST_INPUT);
			}

			dataManagementBusService.registerDataObject(registrationTask.getPath(), registrationDTO, null, userId,
					userName, configurationId, false);

		} catch (HpcException e) {
			// Data object registration failed. Update the task accordingly.
			registrationTask.setResult(false);
			registrationTask.setMessage(e.getMessage());
			registrationTask.setCompleted(Calendar.getInstance());
		}
	}

	/**
	 * Complete a bulk data object registration task. 1. Update task info in DB with
	 * results info. 2. Send an event.
	 *
	 * @param registrationTask The registration task to complete.
	 * @param result           The result of the task (true is successful, false is
	 *                         failed).
	 * @param message          (Optional) If the task failed, a message describing
	 *                         the failure.
	 */
	private void completeBulkDataObjectRegistrationTask(HpcBulkDataObjectRegistrationTask registrationTask,
			boolean result, String message) {
		Calendar completed = Calendar.getInstance();

		try {
			dataManagementService.completeBulkDataObjectRegistrationTask(registrationTask, result, message, completed);

		} catch (HpcException e) {
			logger.error("Failed to complete data object list registration request", e);
		}

		// Send an event.
		addBulkDataObjectRegistrationEvent(registrationTask, result, message, completed);
	}

	/**
	 * Check and update status of a data object registration item
	 *
	 * @param registrationItem The registration item to check.
	 */
	private void updateRegistrationItemStatus(HpcBulkDataObjectRegistrationItem registrationItem) {
		HpcDataObjectRegistrationTaskItem registrationTask = registrationItem.getTask();
		try {
			if (registrationTask.getResult() == null) {
				// This registration item in progress - check its status.

				// If the data object doesn't exist, it means the upload failed and it was
				// removed.
				if (dataManagementService.getDataObject(registrationTask.getPath()) == null) {
					registrationTask.setResult(false);
					registrationTask.setMessage("Data object upload failed");
					registrationTask.setCompleted(Calendar.getInstance());
					registrationTask.setBytesTransferred(null);
					return;
				}

				// Get the System generated metadata.
				HpcSystemGeneratedMetadata metadata = metadataService
						.getDataObjectSystemGeneratedMetadata(registrationTask.getPath());
				registrationTask.setSize(metadata.getSourceSize());

				// Check the upload status.
				if (metadata.getLinkSourcePath() != null) {
					// Registration w/ link completed.
					registrationTask.setResult(true);
					registrationTask.setBytesTransferred(null);

				} else if (HpcDataTransferUploadStatus.ARCHIVED.equals(metadata.getDataTransferStatus())) {
					// Registration completed successfully for this item.
					registrationTask.setResult(true);
					registrationTask.setCompleted(metadata.getDataTransferCompleted());
					registrationTask.setBytesTransferred(metadata.getSourceSize());
					registrationTask.setPercentComplete(100);

					// Calculate the effective transfer speed. Note: there is no transfer in
					// registration w/
					// link
					if (metadata.getDataTransferCompleted() != null && metadata.getDataTransferStarted() != null) {
						long transferTime = metadata.getDataTransferCompleted().getTimeInMillis()
								- metadata.getDataTransferStarted().getTimeInMillis();
						if (transferTime <= 0) {
							transferTime = 1;
						}
						registrationTask.setEffectiveTransferSpeed(toIntExact(
								Optional.ofNullable(metadata.getSourceSize()).orElse(0L) * 1000 / transferTime));
					}

				} else if (HpcDataTransferUploadStatus.FAILED.equals(metadata.getDataTransferStatus())) {
					registrationTask.setResult(false);
					registrationTask.setBytesTransferred(null);
					registrationTask.setPercentComplete(null);

				} else {
					// Registration still in progress. Update bytes transferred and % complete.
					registrationTask.setBytesTransferred(dataTransferService.getDataObjectUploadBytesTransferred(metadata));
					registrationTask.setPercentComplete(dataTransferService.getDataObjectUploadProgress(metadata));
				}
			}

		} catch (HpcException e) {
			logger.error("Failed to check data object registration item status", e);
			registrationTask.setResult(false);
			registrationTask.setMessage(e.getMessage());
			registrationTask.setPercentComplete(null);
		}
	}

	/**
	 * Package a source location into a Globus upload source object.
	 *
	 * @param sourceLocation The source location to package.
	 * @return The packaged Globus upload source.
	 */
	private HpcUploadSource toGlobusUploadSource(HpcFileLocation sourceLocation) {
		HpcUploadSource globusUploadSource = new HpcUploadSource();
		globusUploadSource.setSourceLocation(sourceLocation);
		return globusUploadSource;
	}

	/**
	 * Package a source location into a S3 upload source object.
	 *
	 * @param uploadMethod   The method of upload. If not S_3, null will be
	 *                       returned.
	 * @param sourceLocation The source location to package.
	 * @param sourceURL      The source URL to stream from.
	 * @param sourceSize     The source file size.
	 * @return The packaged S3 upload source.
	 */
	private HpcStreamingUploadSource toS3UploadSource(HpcDataTransferUploadMethod uploadMethod,
			HpcFileLocation sourceLocation, String sourceURL, Long sourceSize) {
		if (!uploadMethod.equals(HpcDataTransferUploadMethod.S_3)) {
			return null;
		}

		HpcStreamingUploadSource s3UploadSource = new HpcStreamingUploadSource();
		s3UploadSource.setSourceLocation(sourceLocation);
		s3UploadSource.setSourceURL(sourceURL);
		s3UploadSource.setSourceSize(sourceSize);
		return s3UploadSource;
	}

	/**
	 * Package a source location into a Google Drive upload source object.
	 *
	 * @param uploadMethod   The method of upload. If not GOOGLE_DRIVE, null will be
	 *                       returned
	 * @param sourceLocation The source location to package.
	 * @param sourceSize     The source file size.
	 * @return The packaged S3 upload source.
	 */
	private HpcStreamingUploadSource toGoogleDriveUploadSource(HpcDataTransferUploadMethod uploadMethod,
			HpcFileLocation sourceLocation, Long sourceSize) {
		if (!uploadMethod.equals(HpcDataTransferUploadMethod.GOOGLE_DRIVE)) {
			return null;
		}

		HpcStreamingUploadSource googleDriveUploadSource = new HpcStreamingUploadSource();
		googleDriveUploadSource.setSourceLocation(sourceLocation);
		googleDriveUploadSource.setSourceSize(sourceSize);
		return googleDriveUploadSource;
	}

	/**
	 * Package a source location into a Google Cloud Storage upload source object.
	 *
	 * @param uploadMethod   The method of upload. If not GOOGLE_CLOUD_STORAGE, null
	 *                       will be returned
	 * @param sourceLocation The source location to package.
	 * @param sourceSize     The source file size.
	 * @return The packaged S3 upload source.
	 */
	private HpcStreamingUploadSource toGoogleCloudStorageUploadSource(HpcDataTransferUploadMethod uploadMethod,
			HpcFileLocation sourceLocation, Long sourceSize) {
		if (!uploadMethod.equals(HpcDataTransferUploadMethod.GOOGLE_CLOUD_STORAGE)) {
			return null;
		}

		HpcStreamingUploadSource googleCloudStorageUploadSource = new HpcStreamingUploadSource();
		googleCloudStorageUploadSource.setSourceLocation(sourceLocation);
		googleCloudStorageUploadSource.setSourceSize(sourceSize);
		return googleCloudStorageUploadSource;
	}

	/**
	 * Upload a list data object files that are located on the local DME server file
	 * system to the archive.
	 *
	 * @param dataObjects           The list of data objects to upload the
	 *                              associated file to the archive object.
	 * @param deleteFileAfterUpload Indicator whether to delete the (source) file
	 *                              after upload
	 * @throws HpcException If failed to upload a file
	 */
	private void uploadDataObjectsFile(List<HpcDataObject> dataObjects, boolean deleteFileAfterUpload)
			throws HpcException {
		for (HpcDataObject dataObject : dataObjects) {
			String path = dataObject.getAbsolutePath();
			logger.info("Upload data from Temporary Archive / File System for: {}", path);

			try {
				// Get the data object system generated metadata.
				HpcSystemGeneratedMetadata systemGeneratedMetadata = metadataService
						.getDataObjectSystemGeneratedMetadata(path);

				if (systemGeneratedMetadata.getDataTransferStatus()
						.equals(HpcDataTransferUploadStatus.IN_TEMPORARY_ARCHIVE)) {
					// Upload the file from the temporary archive.
					uploadDataObjectFile(path,
							dataTransferService.getArchiveFile(systemGeneratedMetadata.getConfigurationId(),
									systemGeneratedMetadata.getS3ArchiveConfigurationId(),
									systemGeneratedMetadata.getDataTransferType(),
									systemGeneratedMetadata.getArchiveLocation().getFileId()),
							systemGeneratedMetadata, deleteFileAfterUpload);

				} else if (systemGeneratedMetadata.getDataTransferStatus()
						.equals(HpcDataTransferUploadStatus.FILE_SYSTEM_READY)) {
					// Update the data transfer status.
					metadataService.updateDataObjectSystemGeneratedMetadata(path, null, null, null,
							HpcDataTransferUploadStatus.FILE_SYSTEM_IN_PROGRESS, null, null, null, null, null, null,
							null, null, null);

					// Upload the file from the file-system asynchronously.
					CompletableFuture.runAsync(() -> {
						try {

							// Since this is executed in a separate thread. Need to get system-account
							// execution again.
							securityService.executeAsSystemAccount(Optional.empty(),
									() -> uploadDataObjectFile(path,
											new File(systemGeneratedMetadata.getSourceLocation().getFileId()),
											systemGeneratedMetadata, deleteFileAfterUpload));

						} catch (HpcException e) {
							logger.error("Failed to execute file system upload task as system account", e);
						}

					}, dataObjectFileSystemUploadTaskExecutor);

				} else {
					throw new HpcException("Unexpected data object upload status for file upload task: "
							+ systemGeneratedMetadata.getDataTransferStatus(), HpcErrorType.UNEXPECTED_ERROR);
				}

			} catch (HpcException e) {
				logger.error("Failed to transfer data from temporary archive / file system: " + path, e);

				// Process the data object registration failure.
				processDataObjectRegistrationFailure(path, e.getMessage());
			}
		}
	}

	/**
	 * Upload a data object file that is located on the local DME server file system
	 * to the archive.
	 *
	 * @param path                    The data object path.
	 * @param file                    The file source file to upload.
	 * @param systemGeneratedMetadata The system generated metadata
	 * @param deleteFileAfterUpload   Indicator whether to delete the (source) file
	 *                                after upload.
	 */
	private void uploadDataObjectFile(String path, File file, HpcSystemGeneratedMetadata systemGeneratedMetadata,
			boolean deleteFileAfterUpload) {
		try {
			// Transfer the data file from the temporary archive / File system into the
			// archive.
			HpcDataObjectUploadResponse uploadResponse = dataTransferService.uploadDataObject(null, null, null, null,
					null, file, false, null, null, null, path, systemGeneratedMetadata.getObjectId(),
					systemGeneratedMetadata.getRegistrarId(), systemGeneratedMetadata.getCallerObjectId(),
					systemGeneratedMetadata.getConfigurationId(),
					systemGeneratedMetadata.getS3ArchiveConfigurationId());

			// Generate archive system generated metadata.
			HpcArchiveObjectMetadata objectMetadata = dataTransferService
					.addSystemGeneratedMetadataToDataObject(uploadResponse.getArchiveLocation(),
							uploadResponse.getDataTransferType(), systemGeneratedMetadata.getConfigurationId(),
							systemGeneratedMetadata.getS3ArchiveConfigurationId(),
							systemGeneratedMetadata.getObjectId(), systemGeneratedMetadata.getRegistrarId())
					.getArchiveObjectMetadata();

			// Delete the file.
			if (deleteFileAfterUpload && !FileUtils.deleteQuietly(file)) {
				logger.error("Failed to delete file: {}", systemGeneratedMetadata.getArchiveLocation().getFileId());
			}

			// Update system metadata of the data object.
			Calendar deepArchiveDate = objectMetadata.getDeepArchiveStatus() != null
					&& objectMetadata.getDeepArchiveStatus().equals(HpcDeepArchiveStatus.IN_PROGRESS)
							? Calendar.getInstance()
							: null;
			metadataService.updateDataObjectSystemGeneratedMetadata(path, uploadResponse.getArchiveLocation(),
					uploadResponse.getDataTransferRequestId(), objectMetadata.getChecksum(),
					uploadResponse.getDataTransferStatus(), uploadResponse.getDataTransferType(), null,
					uploadResponse.getDataTransferCompleted(), null, null, null, objectMetadata.getDeepArchiveStatus(),
					deepArchiveDate, null);

			// Data transfer upload completed successfully. Add an event if needed.
			if (Boolean.TRUE.equals(systemGeneratedMetadata.getRegistrationEventRequired())) {
				addDataTransferUploadEvent(systemGeneratedMetadata.getRegistrarId(), path,
						uploadResponse.getDataTransferStatus(), systemGeneratedMetadata.getSourceLocation(),
						uploadResponse.getDataTransferCompleted(), uploadResponse.getDataTransferType(),
						systemGeneratedMetadata.getConfigurationId(), HpcDataTransferType.GLOBUS);
			}

			// Record a registration result.
			systemGeneratedMetadata.setDataTransferCompleted(uploadResponse.getDataTransferCompleted());
			dataManagementService.addDataObjectRegistrationResult(path, systemGeneratedMetadata, true, null);

		} catch (HpcException e) {
			logger.error("Failed to transfer data from temporary archive / file system: " + path, e);

			// Process the data object registration failure.
			processDataObjectRegistrationFailure(path, e.getMessage());
		}
	}

	/**
	 * add restore request event.
	 *
	 * @param restoreTask The restore task.
	 * @param result      The restore task result.
	 * @param message     A failure message.
	 * @param completed   The completion time.
	 */
	private void addRestoreRequestEvent(HpcDataObjectDownloadTask restoreTask, HpcDownloadResult result, String message,
			Calendar completed) {

		// Format the task ID. If the caller provided a UI URL, then use it to construct
		// a URL link to view this task on UI.
		String taskId = restoreTask.getId();

		try {
			if (result.equals(HpcDownloadResult.COMPLETED)) {
				eventService.addRestoreRequestCompletedEvent(restoreTask.getUserId(), taskId, restoreTask.getPath(),
						completed);
			} else {
				eventService.addRestoreRequestFailedEvent(restoreTask.getUserId(), taskId, restoreTask.getPath(),
						completed, message);
			}

		} catch (HpcException e) {
			logger.error("Failed to add a restore request event", e);
		}
	}

	/**
	 * Complete a data object download task that is RESTORE_REQUESTED 1. Check the
	 * status of restoration. 2. If completed (completed or failed), resume the
	 * download or record failure.
	 *
	 * @param downloadTask The download task to complete.
	 * @throws HpcException on service failure.
	 */
	private void completeRestoreRequestedDataObjectDownloadTask(HpcDataObjectDownloadTask downloadTask)
			throws HpcException {

		String restorationStatus = null;
		try {
			// Get the System generated metadata.
			HpcSystemGeneratedMetadata systemGeneratedMetadata = metadataService
					.getDataObjectSystemGeneratedMetadata(downloadTask.getPath());

			// Get the data object metadata to check for restoration status
			HpcArchiveObjectMetadata objectMetadata = dataTransferService.getDataObjectMetadata(
					systemGeneratedMetadata.getArchiveLocation(), systemGeneratedMetadata.getDataTransferType(),
					systemGeneratedMetadata.getConfigurationId(),
					systemGeneratedMetadata.getS3ArchiveConfigurationId());

			restorationStatus = objectMetadata.getRestorationStatus();
		} catch (Exception e) {
			// Fail the download task if any exception is thrown.
			logger.error("restore task: {} - Failed to process", downloadTask.getId(), e);
		}

		if (restorationStatus != null && restorationStatus.equals("in progress")) {
			logger.info("restore request task: {} - still in-progress", downloadTask.getId());
		} else {
			// Determine the download result.
			HpcDownloadResult result = HpcDownloadResult.FAILED;
			if (restorationStatus != null && restorationStatus.equals("success")) {
				result = HpcDownloadResult.COMPLETED;
			}

			String message = null;
			if (result.equals(HpcDownloadResult.FAILED)
					|| downloadTask.getS3DownloadDestination() != null && downloadTask.getS3DownloadDestination()
							.getDestinationLocation().getFileContainerId().equals("Synchronous Download")) {
				// toggle the status to RESTORED and populate HPC_EVENT to notify the user for
				// sync download
				message = result.equals(HpcDownloadResult.COMPLETED) ? null
						: downloadTask.getDataTransferType() + " transfer failed [" + "Restoration request failed"
								+ "].";
				Calendar completed = Calendar.getInstance();
				dataTransferService.completeDataObjectDownloadTask(downloadTask, result, message, completed, 0);

				if (downloadTask.getCompletionEvent()) {
					// Send a restoration completion event
					addRestoreRequestEvent(downloadTask, result, message, completed);
				}
			} else {
				// toggle the status to RECEIVED for async download
				dataTransferService.resetDataObjectDownloadTask(downloadTask);
			}
		}
	}

	/**
	 * Check and update status of data object that is deep archive in progress
	 *
	 * @param dataObject The data object to check.
	 */
	private void updateDeepArchiveStatus(HpcDataObject dataObject) {
		try {
			// This deep archive status in progress - check if tiered.
			String path = dataObject.getAbsolutePath();

			// Get the System generated metadata.
			HpcSystemGeneratedMetadata systemGeneratedMetadata = metadataService
					.getDataObjectSystemGeneratedMetadata(path);

			// Get the data object metadata.
			HpcArchiveObjectMetadata objectMetadata = dataTransferService.getDataObjectMetadata(
					systemGeneratedMetadata.getArchiveLocation(), systemGeneratedMetadata.getDataTransferType(),
					systemGeneratedMetadata.getConfigurationId(),
					systemGeneratedMetadata.getS3ArchiveConfigurationId());
			HpcDeepArchiveStatus deepArchiveStatus = objectMetadata.getDeepArchiveStatus();

			// Check the storage class.
			if (deepArchiveStatus != null) {

				// Add/Update system generated metadata to iRODs
				metadataService.updateDataObjectSystemGeneratedMetadata(path, null, null, null, null, null, null, null,
						null, null, null, deepArchiveStatus, null, null);
			} else {
				// Check if there is a delay and toggle deep archive status to delayed
				if (dataTieringService.deepArchiveDelayed(systemGeneratedMetadata.getDeepArchiveDate())) {
					metadataService.updateDataObjectSystemGeneratedMetadata(path, null, null, null, null, null, null,
							null, null, null, null, HpcDeepArchiveStatus.DELAYED, null, null);
					// Email administrators to send email with the delayed file
					notificationService
							.sendNotification(new HpcException("deep_archive_status toggled to DELAYED, path: " + path,
									HpcErrorType.DATA_TRANSFER_ERROR, HpcIntegratedSystem.AWS));
				}
			}

		} catch (HpcException e) {
			logger.error("Failed to check deep archive status", e);
		}
	}

	/**
	 * Invoke markProcessedDataObjectDownloadTask w/o throwing exception
	 *
	 * @param downloadTask     The download type
	 * @param dataTransferType The data transfer type.
	 * @param inProcess        The inProcess indicator
	 */
	private void markProcessedDataObjectDownloadTask(HpcDataObjectDownloadTask downloadTask,
			HpcDataTransferType dataTransferType, boolean inProcess) {

		try {
			dataTransferService.markProcessedDataObjectDownloadTask(downloadTask, dataTransferType, false);

		} catch (HpcException e) {
			logger.error(
					"download task: [taskId={}] - Failed to reset in-process indicator [transfer-type={}, destination-type={}]",
					downloadTask.getId(), downloadTask.getDataTransferType(), downloadTask.getDestinationType(), e);
		}
	}

	/**
	 * Check and remove the data object that is older than the retention period
	 *
	 * @param dataObject The data object to process.
	 */
	private void processDeletedDataObject(HpcDataObject dataObject) {
		try {
			String path = dataObject.getAbsolutePath();

			// Get the System generated metadata.
			HpcSystemGeneratedMetadata systemGeneratedMetadata = metadataService
					.getDataObjectSystemGeneratedMetadata(path);

			if (dataManagementService.deletedDataObjectExpired(systemGeneratedMetadata.getDeletedDate())) {
			    
			    // Check if there is a record for the original path
			    // Get the original path by removing the deleted archive base path,
			    // and remove the timestamp appended to the original path if it was soft deleted more than once
			    String originalPath = dataManagementService.getOriginalPathForDeletedDataObject(path,
			        systemGeneratedMetadata.getArchiveLocation());
			    HpcDataObject originalDataObject = dataManagementService.getDataObject(originalPath);
			    
			    // Check if the deleted data object can be permanently removed
			    if(originalDataObject == null || canRemoveDeletedDataObject(path, originalPath)) {
			      dataManagementBusService.deleteDataObject(path, true, null);
			    }
			}

		} catch (HpcException e) {
			logger.error("Failed to process deleted data object", e);
		}
	}

	boolean canRemoveDeletedDataObject(String path, String originalPath) throws HpcException {
      
	    if(originalPath == null || originalPath.isEmpty()) {
	        return true;
	    }
        // Obtain system metadata for the deleted file and the original file
        HpcSystemGeneratedMetadata deletedPathMetadata = metadataService.getDataObjectSystemGeneratedMetadata(path);
        HpcSystemGeneratedMetadata originalPathMetadata = metadataService.getDataObjectSystemGeneratedMetadata(originalPath);
        
        //Check if the physical file exist on the original path
        HpcPathAttributes originalPathAttributes = dataTransferService.getPathAttributes(
            originalPathMetadata.getDataTransferType(), originalPathMetadata.getArchiveLocation(), true,
            originalPathMetadata.getConfigurationId(),
            originalPathMetadata.getS3ArchiveConfigurationId());
        
        if (!originalPathAttributes.getExists() || !originalPathAttributes.getIsFile()) {
          
            // This is an orphaned record, notify and do not delete
            logger.error(
                    "The data object was not found in the archive. S3 Archive ID: "
                            + originalPathMetadata.getS3ArchiveConfigurationId() + ". Archive location: "
                            + originalPathMetadata.getArchiveLocation().getFileContainerId() + ":"
                            + originalPathMetadata.getArchiveLocation().getFileId() + " Path: " + originalPath);

            // Email administrators to notify the orphaned file.
            notificationService
                    .sendNotification(new HpcException("Orphaned data object identified, path: " + originalPath,
                            HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS));
            return false;
        }
      
        // Check if the physical file and the file we are able to delete is different
        if (deletedPathMetadata.getArchiveLocation().getFileId()
            .equals(originalPathMetadata.getArchiveLocation().getFileId())) {
          
          // The archive path for the deleted file and the original file are the same,
          // notify and do not delete
          logger.error(
              "The deleted data object is used by another data object in the archive. S3 Archive ID: "
                  + originalPathMetadata.getS3ArchiveConfigurationId() + ". Archive location: "
                  + originalPathMetadata.getArchiveLocation().getFileContainerId() + ":"
                  + originalPathMetadata.getArchiveLocation().getFileId() + " Paths: [" + path
                  + " ," + originalPath + "]");
          
          // Email administrators to notify that the deleted data object is still used. 
          notificationService
              .sendNotification(new HpcException(
                  "Permanent delete requested for path: " + path + " still used by path: "
                      + originalPath,
                  HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS));
          return false;
        }
        
        return true;
    }
    
	// Collection download breaker. This class is used to determine if processing
	// of collection download should be aborted because the first item in the
	// collection had
	// permission denied
	// to download.
	private class HpcCollectionDownloadBreaker {
		// ---------------------------------------------------------------------//
		// Constructors
		// ---------------------------------------------------------------------//

		public HpcCollectionDownloadBreaker(String taskId) {
			this.taskId = taskId;
		}

		// ---------------------------------------------------------------------//
		// Instance members
		// ---------------------------------------------------------------------//

		// The collection download task ID.
		private String taskId = null;

		// The first download item task ID.
		private String firstDownloadItemTaskId = null;

		// The download items (processed) count.
		private int downloadItemsCount = 0;

		// The collection abort indicator.
		private Boolean abortCollection = null;

		// ---------------------------------------------------------------------//
		// Methods
		// ---------------------------------------------------------------------//

		/**
		 * Check if processing a collection download task needs to be aborted.
		 *
		 * @param downloadItem The last download item processed by the collection
		 *                     download task
		 * @return true if collection download task needs to be aborted.
		 * @throws HpcException If failed to check first download item status.
		 */
		public boolean abortDownload(HpcCollectionDownloadTaskItem downloadItem) throws HpcException {
			if ((abortCollection == null || !abortCollection)
					&& dataTransferService.getCollectionDownloadTaskCancellationRequested(taskId)) {
				// A user request to cancel the collection download was received.
				abortCollection = true;
				logger.info("Abort collection download task [taskId={}]. User requested cancellation", taskId);
			}

			if (abortCollection != null) {
				// The decision to abort or not was made.
				return abortCollection;
			}

			if (firstDownloadItemTaskId == null) {
				// Keep track of the first item in the collection download.
				// If this item faces permission denied, we'll abort the entire collection
				// download
				// processing.
				firstDownloadItemTaskId = downloadItem.getDataObjectDownloadTaskId();
			}

			downloadItemsCount++;
			if (downloadItemsCount % 10 == 0) {
				// We check on the first download task item every 10 items, until confirmed.
				HpcDownloadTaskStatus downloadItemStatus = dataTransferService
						.getDownloadTaskStatus(firstDownloadItemTaskId, HpcDownloadTaskType.DATA_OBJECT);
				if (downloadItemStatus != null && !downloadItemStatus.getInProgress()) {
					// First download item completed. Set the abort indicator.
					abortCollection = downloadItemStatus.getResult().getResult()
							.equals(HpcDownloadResult.FAILED_PERMISSION_DENIED)
							|| downloadItemStatus.getResult().getResult()
									.equals(HpcDownloadResult.FAILED_CREDENTIALS_NEEDED);
					if (abortCollection) {
						logger.info("Abort collection download task [taskId={}]. First item failed [{}]", taskId,
								downloadItemStatus.getResult().getResult());
					}
					return abortCollection;
				}
			}

			return false;
		}
	}

}
