/**
 * HpcDataMigrationBusService.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.bus;

import gov.nih.nci.hpc.dto.datamigration.HpcBulkMigrationRequestDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMetadataMigrationRequestDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationRequestDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationResponseDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskDetailDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationTaskSummaryDTO;
import gov.nih.nci.hpc.exception.HpcException;

import java.util.Calendar;

/**
 * HPC Data Migration Business Service Interface.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public interface HpcDataMigrationBusService {
	/**
	 * Get a paged, scope-enforced summary of top-level migration tasks.
	 *
	 * @param page page number (0-based)
	 * @param pageSize page size
	 * @param scope scope to filter by (optional)
	 * @param userId user ID to filter by (optional)
	 * @param type type to filter by (optional)
	 * @param statusOrResult status or result to filter by (optional)
	 * @param configurationId configuration ID to filter by (optional)
	 * @param createdFrom created from date to filter by (optional)
	 * @param createdTo created to date to filter by (optional)
	 * @param summaryFilter summary filter (optional); when null, only active and completed counts are computed
	 * @return HpcMigrationTaskSummaryDTO containing the summary of migration tasks.
	 * @throws HpcException on service failure or invalid parameters.
	 */
	public HpcMigrationTaskSummaryDTO getMigrationTaskSummary(int page, int pageSize, String scope, String userId,
			String type, String statusOrResult, String configurationId, Calendar createdFrom, Calendar createdTo,
			String summaryFilter) throws HpcException;

	/** 
	 * Get a visible top-level task and a page of its files; return null when the task isn't visible or doesn't exist.
	 *
	 * @param taskId the migration task ID.
	 * @param page page number (0-based)
	 * @param pageSize page size
	 * @param scope scope to filter by (optional)
	 * @return HpcMigrationTaskDetailDTO containing the details of the migration task.
	 * @throws HpcException on service failure or invalid parameters.
	 */
	public HpcMigrationTaskDetailDTO getMigrationTaskDetail(String taskId, int page, int pageSize, String scope)
			throws HpcException;

	/**
	 * Migrate a data object Object to another archive.
	 *
	 * @param path             The data object path.
	 * @param migrationRequest The migration request DTO.
	 * @param alignArchivePath If true, the file is moved within its current archive
	 *                         to align w/ the iRODs path.
	 * @return Migration Response DTO.
	 * @throws HpcException on service failure.
	 */
	public HpcMigrationResponseDTO migrateDataObject(String path, HpcMigrationRequestDTO migrationRequest,
			boolean alignArchivePath) throws HpcException;

	/**
	 * Migrate a collection to another archive.
	 *
	 * @param path             The collection path.
	 * @param migrationRequest The migration request DTO.
	 * @param alignArchivePath If true, the file is moved within its current archive
	 *                         to align w/ the iRODs path.
	 * @return Migration Response DTO.
	 * @throws HpcException on service failure.
	 */
	public HpcMigrationResponseDTO migrateCollection(String path, HpcMigrationRequestDTO migrationRequest,
			boolean alignArchivePath) throws HpcException;

	/**
	 * Migrate data objects or collections. Note: API doesn't support mixed, so user
	 * expected to provide a list of data objects or a list of collections, not
	 * both.
	 *
	 * @param migrationRequest The migration request DTO.
	 * @return Migration Response DTO.
	 * @throws HpcException on service failure.
	 */
	public HpcMigrationResponseDTO migrateDataObjectsOrCollections(HpcBulkMigrationRequestDTO migrationRequest)
			throws HpcException;

	/**
	 * Retry migration task of a data object.
	 *
	 * @param taskId The migration task ID.
	 * @return Migration Response DTO.
	 * @throws HpcException on service failure.
	 */
	public HpcMigrationResponseDTO retryDataObjectMigrationTask(String taskId) throws HpcException;

	/**
	 * Retry migration task of a collection.
	 *
	 * @param taskId          The migration task ID.
	 * @param failedItemsOnly (Optional) if set to true, only failed items of
	 *                        'taskId' will be retried. Otherwise the collection
	 *                        will be re-scanned for a new migration to include any
	 *                        items added since the previous migration attempt.
	 *                        Default to true.
	 * @return Migration Response DTO.
	 * @throws HpcException on service failure.
	 */
	public HpcMigrationResponseDTO retryCollectionMigrationTask(String taskId, Boolean failedItemsOnly)
			throws HpcException;

	/**
	 * Retry migration task of a list of data objects or collections
	 *
	 * @param taskId          The migration task ID.
	 * @param failedItemsOnly (Optional) if set to true, only failed items of
	 *                        'taskId' will be retried. Otherwise the collection
	 *                        will be re-scanned for a new migration to include any
	 *                        items added since the previous migration attempt.
	 *                        Default to true.
	 * @return Migration Response DTO.
	 * @throws HpcException on service failure.
	 */
	public HpcMigrationResponseDTO retryDataObjectsOrCollectionsMigrationTask(String taskId, Boolean failedItemsOnly)
			throws HpcException;

	/**
	 * Migrate metadata.
	 *
	 * @param metadataMigrationRequest The metadata migration request.
	 * @return Migration Response DTO.
	 * @throws HpcException on service failure.
	 */
	public HpcMigrationResponseDTO migrateMetadata(HpcMetadataMigrationRequestDTO metadataMigrationRequest)
			throws HpcException;

	/**
	 * Process received data object migration tasks.
	 *
	 * @throws HpcException on service failure.
	 */
	public void processDataObjectMigrationReceived() throws HpcException;

	/**
	 * Process received collection migration tasks
	 *
	 * @throws HpcException on service failure.
	 */
	public void processCollectionMigrationReceived() throws HpcException;

	/**
	 * Process received data object list migration tasks
	 *
	 * @throws HpcException on service failure.
	 */
	public void processDataObjectListMigrationReceived() throws HpcException;

	/**
	 * Process received collection list migration tasks
	 *
	 * @throws HpcException on service failure.
	 */
	public void processCollectionListMigrationReceived() throws HpcException;
	
	/**
	 * Process received bulk metadata migration tasks.
	 *
	 * @throws HpcException on service failure.
	 */
	public void processBulkMetadataUpdateMigrationReceived() throws HpcException;
	
	/**
	 * Process received data object metadata migration tasks.
	 *
	 * @throws HpcException on service failure.
	 */
	public void processDataObjectMetadataUpdateMigrationReceived() throws HpcException;

	/**
	 * Complete in-progress bulk migration tasks.
	 *
	 * @throws HpcException on service failure.
	 */
	public void completeBulkMigrationInProgress() throws HpcException;

	/**
	 * Assign a migration server to process migration tasks.
	 *
	 * @throws HpcException on service failure.
	 */
	public void assignMigrationServer() throws HpcException;

	/**
	 * Restart data object and collection migration tasks that are in progress.
	 *
	 * @throws HpcException on service failure.
	 */
	public void restartDataMigrationTasks() throws HpcException;

	/**
	 * Process auto-tiering for all data management configurations
	 *
	 * @throws HpcException on service failure.
	 */
	public void processAutoTiering() throws HpcException;

	/**
	 * Process auto-tiering for a given data management configuration ID
	 *
	 * @param configurationId The data management configuration ID.
	 * @return Migration Response DTO.
	 * @throws HpcException on service failure.
	 */
	public HpcMigrationResponseDTO processAutoTiering(String configurationId) throws HpcException;

	/**
	 * Process received bulk auto-tiering migration tasks.
	 *
	 * @throws HpcException on service failure.
	 */
	public void processBulkAutoTieringMigrationReceived() throws HpcException;

	/**
	 * Process received data object auto-tiering migration tasks.
	 *
	 * @throws HpcException on service failure.
	 */
	public void processDataObjectAutoTieringMigrationReceived() throws HpcException;
	
	/**
	 * Process staged metadata attributes.
	 *
	 * @throws HpcException on service failure.
	 */
	public void processStagedMetadataAttributes() throws HpcException;
}
