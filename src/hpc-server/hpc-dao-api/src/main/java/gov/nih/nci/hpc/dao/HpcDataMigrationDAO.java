/**
 * HpcDataDownloadDAO.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao;

import java.util.Calendar;
import java.util.List;
import java.util.Map;

import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationResult;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationStatus;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationType;
import gov.nih.nci.hpc.domain.model.HpcDataMigrationTask;
import gov.nih.nci.hpc.domain.model.HpcDataMigrationTaskResult;
import gov.nih.nci.hpc.domain.model.HpcDataMigrationTaskStatus;
import gov.nih.nci.hpc.domain.model.HpcMigrationTaskFiles;
import gov.nih.nci.hpc.domain.model.HpcStagedMetadataAttribute;
import gov.nih.nci.hpc.exception.HpcException;

import java.sql.Timestamp;
/**
 * HPC Data Download DAO Interface.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public interface HpcDataMigrationDAO {
	/**
	 * Get a page of top-level migration tasks for the dashboard. A null user ID
	 * means no user filter; non-admin scoping must always pass the authenticated
	 * user's ID.
	 *
	 * @param active         True to query active tasks, false for completed tasks.
	 * @param userId         Optional owner filter.
	 * @param type           Optional migration type value.
	 * @param statusOrResult Optional active status or completed result value.
	 * @param configurationId Optional data management configuration filter.
	 * @param createdFrom    Optional inclusive lower created-time bound.
	 * @param createdTo      Optional exclusive upper created-time bound.
	 * @param offset         Zero-based result offset.
	 * @param limit          Maximum number of rows.
	 * @return A page of lean task status rows without list-path CLOBs.
	 * @throws HpcException on database error.
	 */
	public List<HpcDataMigrationTaskStatus> getDashboardMigrationTasks(boolean active, String userId, String type,
			String statusOrResult, String configurationId, Timestamp createdFrom, Timestamp createdTo, int offset,
			int limit) throws HpcException;

	/**
	 * Get a page of dashboard tasks narrowed by an optional summary category.
	 *
	 * @param active         True to query active tasks, false for completed tasks.
     * @param userId         Optional owner filter.
     * @param type           Optional migration type value.
     * @param statusOrResult Optional active status or completed result value.
     * @param configurationId Optional data management configuration filter.
     * @param createdFrom    Optional inclusive lower created-time bound.
     * @param createdTo      Optional exclusive upper created-time bound.
	 * @param summaryFilter Optional category: all, completed, failed, or long-running.
     * @param longRunningBefore Inclusive creation-time cutoff for open long-running tasks.
	 * @param offset zero-based result offset.
	 * @param limit maximum number of rows.
	 * @return A page of task status rows.
	 * @throws HpcException on database error.
	 */
	public List<HpcDataMigrationTaskStatus> getDashboardMigrationTasks(boolean active, String userId, String type,
			String statusOrResult, String configurationId, Timestamp createdFrom, Timestamp createdTo,
			String summaryFilter, Timestamp longRunningBefore, int offset, int limit) throws HpcException;

	/**
	 * Count top-level dashboard tasks matching the provided filters.
	 *
	 * @param active         True to count active tasks, false for completed tasks.
	 * @param userId         Optional owner filter.
	 * @param type           Optional migration type value.
	 * @param statusOrResult Optional active status or completed result value.
	 * @param configurationId Optional data management configuration filter.
	 * @param createdFrom    Optional inclusive lower created-time bound.
	 * @param createdTo      Optional exclusive upper created-time bound.
	 * @return Matching task count.
	 * @throws HpcException on database error.
	 */
	public int countDashboardMigrationTasks(boolean active, String userId, String type, String statusOrResult,
			String configurationId, Timestamp createdFrom, Timestamp createdTo) throws HpcException;

	/**
	 * Count dashboard tasks narrowed by an optional summary category.
	 *
	 * @param active         True to count active tasks, false for completed tasks.
     * @param userId         Optional owner filter.
     * @param type           Optional migration type value.
     * @param statusOrResult Optional active status or completed result value.
     * @param configurationId Optional data management configuration filter.
     * @param createdFrom    Optional inclusive lower created-time bound.
     * @param createdTo      Optional exclusive upper created-time bound.
	 * @param summaryFilter Optional category: all, completed, failed, or long-running.
     * @param longRunningBefore Inclusive creation-time cutoff for open long-running tasks.
	 * @return Matching task count.
	 * @throws HpcException
	 */
	public int countDashboardMigrationTasks(boolean active, String userId, String type, String statusOrResult,
			String configurationId, Timestamp createdFrom, Timestamp createdTo, String summaryFilter,
			Timestamp longRunningBefore) throws HpcException;

	/**
	 * Get scope-wide counts for the dashboard's completed, failed, and long-running categories.
	 * 
	 * @param userId the user ID to filter by (optional)
	 * @param type the migration type to filter by (optional)
	 * @param statusOrResult the migration status or result to filter by (optional)
	 * @param configurationId the data management configuration ID to filter by (optional)
	 * @param createdFrom Optional inclusive lower created-time bound
	 * @param createdTo Optional exclusive upper created-time bound
	 * @param longRunningBefore Inclusive creation-time cutoff for open long-running tasks
	 * @return a map of summary category to count, e.g. {"completed": 10, "failed": 2, "long-running": 1}
	 * @throws HpcException
	 */
	public Map<String, Integer> getDashboardMigrationTaskSummaryCounts(String userId, String type,
			String statusOrResult, String configurationId, Timestamp createdFrom, Timestamp createdTo,
			Timestamp longRunningBefore) throws HpcException;

	/** 
	 * Look up a top-level task, preferring the result. A non-null userId restricts ownership.
	 *
	 * @param taskId the migration task ID.
	 * @param userId the user ID to filter by (optional)
	 * @return migration task status, or null if not found or not owned by the user.
	 * @throws HpcException
	 */
	public HpcDataMigrationTaskStatus getDashboardMigrationTask(String taskId, String userId) throws HpcException;

	/** 
	 * Page a task's file rows and aggregate successful physical migrations over the same scoped set.
	 * 
	 * @param taskId task ID to page
	 * @param userId user ID to filter by (optional)
	 * @param offset offset of first row to return (0-based)
	 * @param limit limit of rows to return
	 * @return a page of task file rows and aggregate successful physical migrations over the same scoped set.
	 * @throws HpcException
	 */
	public HpcMigrationTaskFiles getDashboardMigrationTaskFiles(String taskId, String userId, int offset, int limit)
			throws HpcException;

	/**
	 * Upsert a data migration task. Note: If a new task is inserted,
	 * dataMigrationTask.getId() will be updated with the generated ID.
	 *
	 * @param dataMigrationTask The data migration task to persist.
	 * @throws HpcException on database error.
	 */
	public void upsertDataMigrationTask(HpcDataMigrationTask dataMigrationTask) throws HpcException;

	/**
	 * Get a list of data migration tasks in specific status and type.
	 *
	 * @param status   The data migration status to query for.
	 * @param type     The data migration type to query for.
	 * @param serverId The server ID to get tasks to be processed.
	 * @return A List of data migration tasks
	 * @throws HpcException on service failure.
	 */
	public List<HpcDataMigrationTask> getDataMigrationTasks(HpcDataMigrationStatus status, HpcDataMigrationType type,
			String serverId) throws HpcException;

	/**
	 * Get a list of unassigned data migration tasks.
	 *
	 * @return A List of data migration tasks
	 * @throws HpcException on service failure.
	 */
	public List<HpcDataMigrationTask> getUnassignedDataMigrationTasks() throws HpcException;

	/**
	 * Get a list of active (received or in-progress) data migration tasks of a
	 * specific type for a data management configuration, across all servers.
	 *
	 * @param type            The data migration type to query for.
	 * @param configurationId The data management configuration ID.
	 * @return A List of active data migration tasks
	 * @throws HpcException on service failure.
	 */
	public List<HpcDataMigrationTask> getActiveDataMigrationTasks(HpcDataMigrationType type, String configurationId)
			throws HpcException;

	/**
	 * Get a list of data object migration tasks that associated with specific a
	 * collection migration task
	 *
	 * @param collectionMigrationTaskId The collection migration task id.
	 * @return A List of data object migration tasks
	 * @throws HpcException on service failure.
	 */
	public List<HpcDataMigrationTask> getDataObjectMigrationTasks(String collectionMigrationTaskId) throws HpcException;

	/**
	 * Get a data object migration task that associated with specific a collection
	 * migration task and path.
	 *
	 * @param collectionMigrationTaskId The collection migration task id.
	 * @param path                      The data object path.
	 * @return A data object migration task if found, or null otherwise.
	 * @throws HpcException on service failure.
	 */
	public HpcDataMigrationTask getDataObjectMigrationTask(String collectionMigrationTaskId, String path)
			throws HpcException;

	/**
	 * Get a data object migration task.
	 *
	 * @param id   The migration task ID.
	 * @param type The migration task type (data-object or collection).
	 * @return A data object migration task if found, or null otherwise.
	 * @throws HpcException on service failure.
	 */
	public HpcDataMigrationTask getDataMigrationTask(String id, HpcDataMigrationType type) throws HpcException;

	/**
	 * Get a data object migration task result ID that associated with specific a
	 * collection migration task and path
	 *
	 * @param collectionMigrationTaskId The collection migration task id.
	 * @param path                      The data object path.
	 * @return A data object migration task result ID if found, or null otherwise.
	 * @throws HpcException on service failure.
	 */
	public String getDataObjectMigrationTaskResultId(String collectionMigrationTaskId, String path) throws HpcException;

	/**
	 * Get a migration task result.
	 *
	 * @param id   The migration task ID.
	 * @param type The migration task type (data-object or collection).
	 * @return The migration task result object, or null if not found.
	 * @throws HpcException on database error.
	 */
	public HpcDataMigrationTaskResult getDataMigrationTaskResult(String id, HpcDataMigrationType type)
			throws HpcException;

	/**
	 * Get a list of migration tasks in specific status and type.
	 *
	 * @param parentId The task parent Id to query for.
	 * @param result   The task result to query for.
	 * @return A List of data migration task results.
	 * @throws HpcException on service failure.
	 */
	public List<HpcDataMigrationTaskResult> getDataMigrationResults(String parentId, HpcDataMigrationResult result)
			throws HpcException;

	/**
	 * Delete a data Migration task.
	 *
	 * @param id The data migration task ID.
	 * @throws HpcException on database error.
	 */
	public void deleteDataMigrationTask(String id) throws HpcException;

	/**
	 * Upsert a data migration task result.
	 *
	 * @param dataMigrationTask The data migration task to persist.
	 * @param completed         The time the migration task completed.
	 * @param result            The migration result
	 * @param message           (Optional) error message in case of failure
	 * @throws HpcException on database error.
	 */
	public void upsertDataMigrationTaskResult(HpcDataMigrationTask dataMigrationTask, Calendar completed,
			HpcDataMigrationResult result, String message) throws HpcException;

	/**
	 * Update the status of all data migration tasks.
	 *
	 * @param fromStatus      Only update tasks in this status.
	 * @param inProcess       The in-process value to set.
	 * @param serverId        The server ID to update task status for.
	 * @param percentComplete The percent complete.
	 * @param toStatus        The status to set
	 * @throws HpcException on database error.
	 */
	public void setDataMigrationTasksStatus(HpcDataMigrationStatus fromStatus, boolean inProcess, String serverId,
			int percentComplete, HpcDataMigrationStatus toStatus) throws HpcException;

	/**
	 * Get result counts for items in a collection migration task
	 *
	 * @param collectionMigrationTaskId The collection migration task id.
	 * @return Map of migration result values to counts.
	 * @throws HpcException on database error.
	 */
	public Map<HpcDataMigrationResult, Integer> getCollectionMigrationResultCount(String collectionMigrationTaskId)
			throws HpcException;

	/**
	 * Set a migration task in-process value.
	 *
	 * @param id        The data migration task ID.
	 * @param inProcess The value to set.
	 * @return True if the value of inProcess was actually updated.
	 * @throws HpcException on database error.
	 */
	public boolean setDataMigrationTaskInProcess(String id, boolean inProcess) throws HpcException;

	/**
	 * Set a migration task server-id.
	 *
	 * @param id       The data migration task ID.
	 * @param serverId The server ID to work this task.
	 * @throws HpcException on database error.
	 */
	public void setDataMigrationTaskServerId(String id, String serverId) throws HpcException;

	/**
	 * Update a bulk data migration precent complete.
	 *
	 * @param id The bulk data migration task ID (collection, list of objects, list
	 *           of collections)
	 * @throws HpcException on database error.
	 */
	public void updateBulkDataMigrationTaskPercentComplete(String id) throws HpcException;

	/**
	 * Cleanup migration tasks that are completed w/ result.
	 *
	 * @return The number of records cleand up.
	 * @throws HpcException on database error.
	 */
	public int cleanupDataMigrationTasks() throws HpcException;

	/**
	 * Get staged metadata attributes for processing.
	 *
	 * @return A list of staged metadata attribute.
	 * @throws HpcException on database error.
	 */
	public List<HpcStagedMetadataAttribute> getStagedMetadataAttributes() throws HpcException;
	
	/**
	 * Claim a staged metadata attribute for processing. Uses an atomic update so
	 * that only one server node claims each row in a multi-node deployment.
	 *
	 * @param stagedMetadataAttribute The staged metadata entry to claim.
	 * @return true if the row was successfully claimed, false if another node
	 *         already claimed it.
	 * @throws HpcException on database error.
	 */
	public boolean claimStagedMetadataAttribute(HpcStagedMetadataAttribute stagedMetadataAttribute)
			throws HpcException;

	/**
	 * Cleanup staged metadata attributes processed.
	 *
	 * @param stagedMetadataAttribute The staged metadata to be cleaned up
	 * @return The number of records cleaned up.
	 * @throws HpcException on database error.
	 */
	public int cleanupStagedMetadataAttribute(HpcStagedMetadataAttribute stagedMetadataAttribute) throws HpcException;

	/**
	 * Reset in-process staged metadata attributes.
	 *
	 * @throws HpcException on database error.
	 */
	public void resetStagedMetadataAttribute() throws HpcException;
}
