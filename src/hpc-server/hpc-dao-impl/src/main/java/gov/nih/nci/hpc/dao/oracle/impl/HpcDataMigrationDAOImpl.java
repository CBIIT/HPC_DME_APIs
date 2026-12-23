/**
 * HpcDataMigrationDAOImpl.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.oracle.impl;

import static gov.nih.nci.hpc.util.HpcUtil.fromPathsString;
import static gov.nih.nci.hpc.util.HpcUtil.toPathsString;

import java.sql.Types;
import java.util.AbstractMap;
import java.util.Calendar;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.support.SqlLobValue;
import org.springframework.jdbc.support.lob.DefaultLobHandler;
import org.springframework.jdbc.support.lob.LobHandler;
import org.springframework.transaction.annotation.Transactional;

import gov.nih.nci.hpc.dao.HpcDataMigrationDAO;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationResult;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationStatus;
import gov.nih.nci.hpc.domain.datamigration.HpcDataMigrationType;
import gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.model.HpcDataMigrationTask;
import gov.nih.nci.hpc.domain.model.HpcDataMigrationTaskResult;
import gov.nih.nci.hpc.domain.model.HpcDataMigrationTaskStatus;
import gov.nih.nci.hpc.domain.model.HpcMigrationTaskFiles;
import gov.nih.nci.hpc.domain.model.HpcStagedMetadataAttribute;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.exception.HpcException;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.support.SqlLobValue;
import org.springframework.jdbc.support.lob.DefaultLobHandler;
import org.springframework.jdbc.support.lob.LobHandler;

import java.sql.Timestamp;
import java.sql.Types;
import java.util.*;

import static gov.nih.nci.hpc.util.HpcUtil.fromPathsString;
import static gov.nih.nci.hpc.util.HpcUtil.toPathsString;

/**
 * HPC Data Migration DAO Implementation.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcDataMigrationDAOImpl implements HpcDataMigrationDAO {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// SQL Queries.
	
	// The following queries are used for upserting and retrieving data migration tasks and results.
	
	private static final String UPSERT_DATA_MIGRATION_TASK_SQL = "merge into HPC_DATA_MIGRATION_TASK using dual on (ID = ?) "
			+ "when matched then update set PARENT_ID = ?, USER_ID = ?, PATH = ?, CONFIGURATION_ID = ?, FROM_S3_ARCHIVE_CONFIGURATION_ID = ?, "
			+ "TO_S3_ARCHIVE_CONFIGURATION_ID = ?, TYPE = ?, STATUS = ?, CREATED = ?, ALIGN_ARCHIVE_PATH = ?, DATA_SIZE = ?, PERCENT_COMPLETE = ?, SERVER_ID = ?, "
			+ "RETRY_TASK_ID = ?, RETRY_USER_ID = ?, RETRY_FAILED_ITEMS_ONLY = ?, METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID = ?, "
			+ "METADATA_TO_ARCHIVE_FILE_CONTAINER_ID = ?, METADATA_ARCHIVE_FILE_ID_PATTERN = ?, FROM_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID = ?, FROM_S3_ARCHIVE_LOCATION_FILE_ID = ? "
			+ "when not matched then insert (ID, PARENT_ID, USER_ID, PATH, CONFIGURATION_ID, FROM_S3_ARCHIVE_CONFIGURATION_ID, "
			+ "TO_S3_ARCHIVE_CONFIGURATION_ID, TYPE, STATUS, CREATED, ALIGN_ARCHIVE_PATH, DATA_SIZE, PERCENT_COMPLETE, SERVER_ID, RETRY_TASK_ID, RETRY_USER_ID, "
			+ "RETRY_FAILED_ITEMS_ONLY, METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID, METADATA_TO_ARCHIVE_FILE_CONTAINER_ID, METADATA_ARCHIVE_FILE_ID_PATTERN, "
			+ "FROM_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID, FROM_S3_ARCHIVE_LOCATION_FILE_ID) "
			+ "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ";

	private static final String UPDATE_DATA_MIGRATION_TASK_CLOBS_SQL = "update HPC_DATA_MIGRATION_TASK set DATA_OBJECT_PATHS = ?, COLLECTION_PATHS = ? where ID = ?";

	private static final String UPSERT_DATA_MIGRATION_TASK_RESULT_SQL = "merge into HPC_DATA_MIGRATION_TASK_RESULT using dual on (ID = ?) "
			+ "when matched then update set PARENT_ID = ?, USER_ID = ?, PATH = ?, CONFIGURATION_ID = ?, FROM_S3_ARCHIVE_CONFIGURATION_ID = ?, "
			+ "TO_S3_ARCHIVE_CONFIGURATION_ID = ?, TYPE = ?, RESULT = ?, CREATED = ?, COMPLETED = ?, MESSAGE = ?, "
			+ "FROM_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID = ?, FROM_S3_ARCHIVE_LOCATION_FILE_ID = ?, "
			+ "TO_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID = ?, TO_S3_ARCHIVE_LOCATION_FILE_ID = ?, SERVER_ID = ?, ALIGN_ARCHIVE_PATH = ?, DATA_SIZE = ?, "
			+ "RETRY_TASK_ID = ?, RETRY_USER_ID = ?, METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID = ?, "
			+ "METADATA_TO_ARCHIVE_FILE_CONTAINER_ID = ?, METADATA_ARCHIVE_FILE_ID_PATTERN = ? "
			+ "when not matched then insert (ID, PARENT_ID, USER_ID, PATH, CONFIGURATION_ID, FROM_S3_ARCHIVE_CONFIGURATION_ID, "
			+ "TO_S3_ARCHIVE_CONFIGURATION_ID, TYPE, RESULT, CREATED, COMPLETED, MESSAGE, FROM_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID, "
			+ "FROM_S3_ARCHIVE_LOCATION_FILE_ID, TO_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID, TO_S3_ARCHIVE_LOCATION_FILE_ID, SERVER_ID, "
			+ "ALIGN_ARCHIVE_PATH, DATA_SIZE, RETRY_TASK_ID, RETRY_USER_ID, METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID, "
			+ "METADATA_TO_ARCHIVE_FILE_CONTAINER_ID, METADATA_ARCHIVE_FILE_ID_PATTERN) "
			+ "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ";

	private static final String UPDATE_DATA_MIGRATION_TASK_RESULT_CLOBS_SQL = "update HPC_DATA_MIGRATION_TASK_RESULT set DATA_OBJECT_PATHS = ?, COLLECTION_PATHS = ? where ID = ?";

	private static final String SET_DATA_MIGRATION_TASKS_STATUS_SQL = "update HPC_DATA_MIGRATION_TASK set STATUS = ?, IN_PROCESS = ?, PERCENT_COMPLETE = ? where STATUS = ? and SERVER_ID = ?";

	private static final String DELETE_DATA_MIGRATION_TASK_SQL = "delete from HPC_DATA_MIGRATION_TASK where ID = ?";

	private static final String GET_DATA_MIGRATION_TASKS_SQL = "select * from HPC_DATA_MIGRATION_TASK where STATUS = ? and TYPE = ? and SERVER_ID = ?";

	private static final String GET_UNASSIGNED_DATA_MIGRATION_TASKS_SQL = "select * from HPC_DATA_MIGRATION_TASK where STATUS in ('RECEIVED', 'AUTO_TIERING_RECEIVED') and SERVER_ID is null";

	private static final String GET_ACTIVE_DATA_MIGRATION_TASKS_SQL = "select * from HPC_DATA_MIGRATION_TASK where TYPE = ? and CONFIGURATION_ID = ? and STATUS in ('RECEIVED', 'IN_PROGRESS')";

	private static final String GET_DATA_OBJECT_MIGRATION_TASKS_SQL = "select * from HPC_DATA_MIGRATION_TASK  where PARENT_ID = ?";

	private static final String GET_DATA_OBJECT_MIGRATION_TASK_BY_PARENT_AND_PATH_SQL = "select * from HPC_DATA_MIGRATION_TASK where PARENT_ID = ? and PATH = ?";

	private static final String GET_DATA_MIGRATION_TASK_SQL = "select * from HPC_DATA_MIGRATION_TASK where ID = ? and TYPE = ?";

	private static final String GET_DATA_OBJECT_MIGRATION_TASK_RESULT_ID_SQL = "select ID from HPC_DATA_MIGRATION_TASK_RESULT where PARENT_ID = ? and PATH = ?";

	private static final String GET_DATA_MIGRATION_TASK_RESULT_SQL = "select * from HPC_DATA_MIGRATION_TASK_RESULT where ID = ? and TYPE = ?";

	private static final String GET_DATA_MIGRATION_TASK_RESULTS_SQL = "select * from HPC_DATA_MIGRATION_TASK_RESULT where PARENT_ID = ? and RESULT = ?";

	private static final String GET_COLLECTION_MIGRATION_RESULT_COUNT_SQL = "select RESULT, count(RESULT) as COUNT from HPC_DATA_MIGRATION_TASK_RESULT where PARENT_ID = ? group by RESULT";

	private static final String DASHBOARD_FILE_TYPES = "('DATA_OBJECT', 'DATA_OBJECT_METADATA_UPDATE')";

	private static final String DASHBOARD_TASK_COLUMNS = """
			TASK.ID, TASK.PARENT_ID, TASK.USER_ID, TASK.PATH, TASK.CONFIGURATION_ID,
			TASK.FROM_S3_ARCHIVE_CONFIGURATION_ID, TASK.TO_S3_ARCHIVE_CONFIGURATION_ID, TASK.TYPE,
			TASK.CREATED, TASK.SERVER_ID, TASK.ALIGN_ARCHIVE_PATH, TASK.RETRY_TASK_ID, TASK.RETRY_USER_ID,
			TASK.METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID, TASK.METADATA_TO_ARCHIVE_FILE_CONTAINER_ID,
			TASK.FROM_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID, TASK.FROM_S3_ARCHIVE_LOCATION_FILE_ID,
			""";

	private static final String DASHBOARD_RESULT_LOCATION_COLUMNS = """
			TASK.TO_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID, TASK.TO_S3_ARCHIVE_LOCATION_FILE_ID,
			""";

	private static final String DASHBOARD_PAGE_SIZES_SQL = """
			), file_sizes as (
				select CHILD.PARENT_ID, CHILD.DATA_SIZE
				from paged_tasks TASK join HPC_DATA_MIGRATION_TASK_RESULT CHILD on CHILD.PARENT_ID = TASK.ID
				where TASK.TYPE not in %1$s and CHILD.TYPE in %1$s%2$s
				union all
				select CHILD.PARENT_ID, CHILD.DATA_SIZE
				from paged_tasks TASK join HPC_DATA_MIGRATION_TASK CHILD on CHILD.PARENT_ID = TASK.ID
				where TASK.TYPE not in %1$s and CHILD.TYPE in %1$s%2$s
				and not exists (select 1 from HPC_DATA_MIGRATION_TASK_RESULT RESULT where RESULT.ID = CHILD.ID)
			)
			select %3$s
				case when TASK.TYPE in %1$s then TASK.DATA_SIZE else totals.TOTAL_SIZE end as DATA_SIZE
			from paged_tasks TASK left join (
				select PARENT_ID, sum(DATA_SIZE) as TOTAL_SIZE from file_sizes group by PARENT_ID
			) totals on totals.PARENT_ID = TASK.ID
			order by TASK.CREATED desc, TASK.ID desc
			""";

	private static final String DASHBOARD_FILE_PAGE_SQL = """
			select file_page.*, totals.TOTAL_COUNT, totals.TOTAL_MIGRATED_BYTES, totals.SUCCESSFUL_ITEM_COUNT
			from (
				select count(*) as TOTAL_COUNT,
					case when count(case when TYPE = 'DATA_OBJECT' and RESULT = 'COMPLETED'
						and DATA_SIZE is null then 1 end) = 0
					then coalesce(sum(case when TYPE = 'DATA_OBJECT' and RESULT = 'COMPLETED' then DATA_SIZE end), 0)
					end as TOTAL_MIGRATED_BYTES,
					count(case when RESULT = 'COMPLETED' then 1 end) as SUCCESSFUL_ITEM_COUNT
				from files
			) totals
			left join (
				select * from files order by CREATED desc nulls last, ID
				offset ? rows fetch next ? rows only
			) file_page on 1 = 1
			order by file_page.CREATED desc nulls last, file_page.ID
			""";

	private static final String SET_MIGRATION_TASK_IN_PROCESS_SQL = "update HPC_DATA_MIGRATION_TASK set IN_PROCESS = ? where ID = ? and IN_PROCESS != ?";

	private static final String SET_MIGRATION_TASK_SERVER_ID_SQL = "update HPC_DATA_MIGRATION_TASK set SERVER_ID = ?, IN_PROCESS = ? where ID = ?";

	private static final String CLEANUP_DATA_MIGRATION_TASKS_SQL = "delete from HPC_DATA_MIGRATION_TASK task where exists (select result.id from HPC_DATA_MIGRATION_TASK_RESULT result where task.id = result.id)";

	private static final String UPDATE_BULK_MIGRATION_TASK_PERCENT_COMPLETE_SQL = "update HPC_DATA_MIGRATION_TASK set PERCENT_COMPLETE = "
			+ "(select FLOOR(sum(transferred) / sum(total) * 100) from "
			+ "(select COALESCE(sum(DATA_SIZE), 0) as total, COALESCE(sum(DATA_SIZE), 0) as transferred from HPC_DATA_MIGRATION_TASK_RESULT where PARENT_ID = ? "
			+ "union all select COALESCE(sum(DATA_SIZE), 0) as total, COALESCE(sum(PERCENT_COMPLETE / 100 * DATA_SIZE), 0) as transferred from HPC_DATA_MIGRATION_TASK where PARENT_ID = ?)) "
			+ "where ID = ? and STATUS = ? and TYPE != ?";
	
	// The following queries are used for retrieving staged metadata attributes for processing and tracking migrated attributes.
	
	private static final String GET_STAGED_METADATA_ATTRIBUTES_SQL = "select * from HPC_STAGED_METADATA_ATTRIBUTES where IN_PROCESS = 0";
	
	private static final String CLAIM_STAGED_METADATA_ATTRIBUTE_SQL = "update HPC_STAGED_METADATA_ATTRIBUTES set IN_PROCESS = 1 where PATH = ? and META_ATTR_NAME = ? and IN_PROCESS = 0";

	private static final String CLEANUP_STAGED_METADATA_ATTRIBUTE_SQL = "delete from HPC_STAGED_METADATA_ATTRIBUTES where path = ? and meta_attr_name = ? ";
	
	private static final String INSERT_MIGRATED_METADATA_ATTRIBUTE_SQL = "insert into HPC_MIGRATED_METADATA_ATTRIBUTES ( "
			+ "PATH, META_ATTR_NAME, META_ATTR_VALUE, COMPLETED) values (?, ?, ?, ?)";

	private static final String RESET_STAGED_METADATA_ATTRIBUTE_SQL = "update HPC_STAGED_METADATA_ATTRIBUTES set IN_PROCESS = 0 where IN_PROCESS = 1";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The Spring JDBC Template instance.
   @Autowired
   @Qualifier("hpcOracleJdbcTemplate")
   private JdbcTemplate jdbcTemplate = null;

	// Lob handler
	private LobHandler lobHandler = new DefaultLobHandler();

	// HpcDataMigrationTask table to object mapper.
	private RowMapper<HpcDataMigrationTask> dataMigrationTaskRowMapper = (rs, rowNum) -> {
		HpcDataMigrationTask dataMigrationTask = new HpcDataMigrationTask();
		dataMigrationTask.setId(rs.getString("ID"));
		dataMigrationTask.setParentId(rs.getString("PARENT_ID"));
		dataMigrationTask.setUserId(rs.getString("USER_ID"));
		dataMigrationTask.setPath(rs.getString("PATH"));
		dataMigrationTask.getDataObjectPaths().addAll(fromPathsString(rs.getString("DATA_OBJECT_PATHS")));
		dataMigrationTask.getCollectionPaths().addAll(fromPathsString(rs.getString("COLLECTION_PATHS")));
		dataMigrationTask.setConfigurationId(rs.getString("CONFIGURATION_ID"));
		dataMigrationTask.setFromS3ArchiveConfigurationId(rs.getString("FROM_S3_ARCHIVE_CONFIGURATION_ID"));
		dataMigrationTask.setToS3ArchiveConfigurationId(rs.getString("TO_S3_ARCHIVE_CONFIGURATION_ID"));
		dataMigrationTask.setType(HpcDataMigrationType.fromValue(rs.getString(("TYPE"))));
		dataMigrationTask.setStatus(HpcDataMigrationStatus.fromValue(rs.getString(("STATUS"))));
		dataMigrationTask.setInProcess(rs.getBoolean("IN_PROCESS"));
		dataMigrationTask.setServerId(rs.getString("SERVER_ID"));
		dataMigrationTask.setAlignArchivePath(rs.getBoolean("ALIGN_ARCHIVE_PATH"));
		dataMigrationTask.setPercentComplete(rs.getInt("PERCENT_COMPLETE"));
		dataMigrationTask.setSize(rs.getLong("DATA_SIZE"));
		dataMigrationTask.setRetryTaskId(rs.getString("RETRY_TASK_ID"));
		dataMigrationTask.setRetryUserId(rs.getString("RETRY_USER_ID"));
		dataMigrationTask
				.setMetadataFromArchiveFileContainerId(rs.getString("METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID"));
		dataMigrationTask.setMetadataToArchiveFileContainerId(rs.getString("METADATA_TO_ARCHIVE_FILE_CONTAINER_ID"));
		dataMigrationTask.setMetadataArchiveFileIdPattern(rs.getString("METADATA_ARCHIVE_FILE_ID_PATTERN"));

		HpcFileLocation fromS3ArchiveLocation = new HpcFileLocation();
		fromS3ArchiveLocation.setFileContainerId(rs.getString("FROM_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID"));
		fromS3ArchiveLocation.setFileId(rs.getString("FROM_S3_ARCHIVE_LOCATION_FILE_ID"));
		if(!StringUtils.isEmpty(fromS3ArchiveLocation.getFileContainerId()) &&
				!StringUtils.isEmpty(fromS3ArchiveLocation.getFileId())) {
			dataMigrationTask.setFromS3ArchiveLocation(fromS3ArchiveLocation);
		}

		if (rs.getObject("RETRY_FAILED_ITEMS_ONLY") != null) {
			dataMigrationTask.setRetryFailedItemsOnly(rs.getBoolean("RETRY_FAILED_ITEMS_ONLY"));
		}

		Calendar created = Calendar.getInstance();
		created.setTime(rs.getTimestamp("CREATED"));
		dataMigrationTask.setCreated(created);

		return dataMigrationTask;
	};

	// HpcDataMigrationTaskResult table to object mapper.
	private RowMapper<HpcDataMigrationTaskResult> dataMigrationTaskResultRowMapper = (rs, rowNum) -> {
		HpcDataMigrationTaskResult dataMigrationTaskResult = new HpcDataMigrationTaskResult();
		dataMigrationTaskResult.setId(rs.getString("ID"));
		dataMigrationTaskResult.setParentId(rs.getString("PARENT_ID"));
		dataMigrationTaskResult.setUserId(rs.getString("USER_ID"));
		dataMigrationTaskResult.setPath(rs.getString("PATH"));
		dataMigrationTaskResult.setConfigurationId(rs.getString("CONFIGURATION_ID"));
		dataMigrationTaskResult.setFromS3ArchiveConfigurationId(rs.getString("FROM_S3_ARCHIVE_CONFIGURATION_ID"));
		dataMigrationTaskResult.setToS3ArchiveConfigurationId(rs.getString("TO_S3_ARCHIVE_CONFIGURATION_ID"));
		dataMigrationTaskResult
				.setMetadataFromArchiveFileContainerId(rs.getString("METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID"));
		dataMigrationTaskResult
				.setMetadataToArchiveFileContainerId(rs.getString("METADATA_TO_ARCHIVE_FILE_CONTAINER_ID"));
		dataMigrationTaskResult.setMetadataArchiveFileIdPattern(rs.getString("METADATA_ARCHIVE_FILE_ID_PATTERN"));

		HpcFileLocation fromS3ArchiveLocation = new HpcFileLocation();
		fromS3ArchiveLocation.setFileContainerId(rs.getString("FROM_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID"));
		fromS3ArchiveLocation.setFileId(rs.getString("FROM_S3_ARCHIVE_LOCATION_FILE_ID"));
		dataMigrationTaskResult.setFromS3ArchiveLocation(fromS3ArchiveLocation);

		HpcFileLocation toS3ArchiveLocation = new HpcFileLocation();
		toS3ArchiveLocation.setFileContainerId(rs.getString("TO_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID"));
		toS3ArchiveLocation.setFileId(rs.getString("TO_S3_ARCHIVE_LOCATION_FILE_ID"));
		dataMigrationTaskResult.setToS3ArchiveLocation(toS3ArchiveLocation);

		dataMigrationTaskResult.setType(HpcDataMigrationType.fromValue(rs.getString(("TYPE"))));
		dataMigrationTaskResult.setMessage(rs.getString("MESSAGE"));
		dataMigrationTaskResult.setResult(HpcDataMigrationResult.fromValue(rs.getString(("RESULT"))));

		Calendar created = Calendar.getInstance();
		created.setTime(rs.getTimestamp("CREATED"));
		dataMigrationTaskResult.setCreated(created);

		java.sql.Timestamp completedTimestamp = rs.getTimestamp("COMPLETED");
		if (completedTimestamp != null) {
			Calendar completed = Calendar.getInstance();
			completed.setTime(completedTimestamp);
			dataMigrationTaskResult.setCompleted(completed);
		}

		dataMigrationTaskResult.getDataObjectPaths().addAll(fromPathsString(rs.getString("DATA_OBJECT_PATHS")));
		dataMigrationTaskResult.getCollectionPaths().addAll(fromPathsString(rs.getString("COLLECTION_PATHS")));
		dataMigrationTaskResult.setServerId(rs.getString("SERVER_ID"));
		dataMigrationTaskResult.setAlignArchivePath(rs.getBoolean("ALIGN_ARCHIVE_PATH"));
		dataMigrationTaskResult.setSize(rs.getLong("DATA_SIZE"));
		dataMigrationTaskResult.setRetryTaskId(rs.getString("RETRY_TASK_ID"));
		dataMigrationTaskResult.setRetryUserId(rs.getString("RETRY_USER_ID"));

		return dataMigrationTaskResult;
	};

	private RowMapper<HpcDataMigrationTaskStatus> dashboardMigrationTaskRowMapper(boolean active) {
		return (rs, rowNum) -> {
			HpcDataMigrationTaskStatus taskStatus = new HpcDataMigrationTaskStatus();
			if (active) {
				HpcDataMigrationTask task = new HpcDataMigrationTask();
				task.setId(rs.getString("ID"));
				task.setParentId(rs.getString("PARENT_ID"));
				task.setUserId(rs.getString("USER_ID"));
				task.setPath(rs.getString("PATH"));
				task.setConfigurationId(rs.getString("CONFIGURATION_ID"));
				task.setFromS3ArchiveConfigurationId(rs.getString("FROM_S3_ARCHIVE_CONFIGURATION_ID"));
				task.setToS3ArchiveConfigurationId(rs.getString("TO_S3_ARCHIVE_CONFIGURATION_ID"));
				task.setMetadataFromArchiveFileContainerId(rs.getString("METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID"));
				task.setMetadataToArchiveFileContainerId(rs.getString("METADATA_TO_ARCHIVE_FILE_CONTAINER_ID"));
				task.setFromS3ArchiveLocation(getDashboardLocation(rs, "FROM"));
				task.setType(HpcDataMigrationType.fromValue(rs.getString("TYPE")));
				task.setStatus(HpcDataMigrationStatus.fromValue(rs.getString("STATUS")));
				task.setInProcess(rs.getBoolean("IN_PROCESS"));
				task.setServerId(rs.getString("SERVER_ID"));
				task.setAlignArchivePath(rs.getBoolean("ALIGN_ARCHIVE_PATH"));
				task.setPercentComplete(rs.getInt("PERCENT_COMPLETE"));
				long size = rs.getLong("DATA_SIZE");
				task.setSize(rs.wasNull() ? null : size);
				task.setRetryTaskId(rs.getString("RETRY_TASK_ID"));
				task.setRetryUserId(rs.getString("RETRY_USER_ID"));
				task.setCreated(getDashboardTimestamp(rs.getTimestamp("CREATED")));
				taskStatus.setInProgress(true);
				taskStatus.setTask(task);
			} else {
				HpcDataMigrationTaskResult result = new HpcDataMigrationTaskResult();
				result.setId(rs.getString("ID"));
				result.setParentId(rs.getString("PARENT_ID"));
				result.setUserId(rs.getString("USER_ID"));
				result.setPath(rs.getString("PATH"));
				result.setConfigurationId(rs.getString("CONFIGURATION_ID"));
				result.setFromS3ArchiveConfigurationId(rs.getString("FROM_S3_ARCHIVE_CONFIGURATION_ID"));
				result.setToS3ArchiveConfigurationId(rs.getString("TO_S3_ARCHIVE_CONFIGURATION_ID"));
				result.setMetadataFromArchiveFileContainerId(rs.getString("METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID"));
				result.setMetadataToArchiveFileContainerId(rs.getString("METADATA_TO_ARCHIVE_FILE_CONTAINER_ID"));
				result.setFromS3ArchiveLocation(getDashboardLocation(rs, "FROM"));
				result.setToS3ArchiveLocation(getDashboardLocation(rs, "TO"));
				result.setType(HpcDataMigrationType.fromValue(rs.getString("TYPE")));
				result.setResult(HpcDataMigrationResult.fromValue(rs.getString("RESULT")));
				result.setMessage(rs.getString("MESSAGE"));
				result.setServerId(rs.getString("SERVER_ID"));
				result.setAlignArchivePath(rs.getBoolean("ALIGN_ARCHIVE_PATH"));
				long size = rs.getLong("DATA_SIZE");
				result.setSize(rs.wasNull() ? null : size);
				result.setRetryTaskId(rs.getString("RETRY_TASK_ID"));
				result.setRetryUserId(rs.getString("RETRY_USER_ID"));
				result.setCreated(getDashboardTimestamp(rs.getTimestamp("CREATED")));
				result.setCompleted(getDashboardTimestamp(rs.getTimestamp("COMPLETED")));
				taskStatus.setInProgress(false);
				taskStatus.setResult(result);
			}
			return taskStatus;
		};
	}

	// Mapper to get a dashboard file location from a result set.
	private HpcFileLocation getDashboardLocation(java.sql.ResultSet rs, String direction) throws java.sql.SQLException {
		String bucket = rs.getString(direction + "_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID");
		String fileId = rs.getString(direction + "_S3_ARCHIVE_LOCATION_FILE_ID");
		if (StringUtils.isBlank(bucket) && StringUtils.isBlank(fileId)) {
			return null;
		}
		HpcFileLocation location = new HpcFileLocation();
		location.setFileContainerId(bucket);
		location.setFileId(fileId);
		return location;
	}

	// Mapper to get a Calendar timestamp for dashboard migration tasks and results.
	private Calendar getDashboardTimestamp(Timestamp timestamp) {
		if (timestamp == null) {
			return null;
		}
		Calendar calendar = Calendar.getInstance();
		calendar.setTime(timestamp);
		return calendar;
	}

	// Mapper to get a specific result count of items in a collection migration
	// task.
	private RowMapper<Map.Entry<HpcDataMigrationResult, Integer>> collectionMigrationResultCountRowMapper = (rs,
			rowNum) -> {
		return new AbstractMap.SimpleEntry<HpcDataMigrationResult, Integer>(
				HpcDataMigrationResult.fromValue(rs.getString("RESULT")), rs.getInt("COUNT"));
	};
	
	// Mapper to get staged metadata entries for processing
	private RowMapper<HpcStagedMetadataAttribute> stagedMetadataAttributesRowMapper = (rs, rowNum) -> {
		HpcStagedMetadataAttribute metadataEntry = new HpcStagedMetadataAttribute();
		metadataEntry.setPath(rs.getString("PATH"));
		metadataEntry.setAttribute(rs.getString("META_ATTR_NAME"));
		metadataEntry.setValue(rs.getString("META_ATTR_VALUE"));

		return metadataEntry;
	};

	// The Logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Constructor for Spring Dependency Injection. */
	private HpcDataMigrationDAOImpl() {
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	// ---------------------------------------------------------------------//
	// HpcDataMigrationDAO Interface Implementation
	// ---------------------------------------------------------------------//

	@Override
	public List<HpcDataMigrationTaskStatus> getDashboardMigrationTasks(boolean active, String userId, String type,
			String statusOrResult, String configurationId, Timestamp createdFrom, Timestamp createdTo, int offset,
			int limit) throws HpcException {
		return getDashboardMigrationTasks(active, userId, type, statusOrResult, configurationId, createdFrom,
				createdTo, null, null, offset, limit);
	}

	@Override
	public List<HpcDataMigrationTaskStatus> getDashboardMigrationTasks(boolean active, String userId, String type,
			String statusOrResult, String configurationId, Timestamp createdFrom, Timestamp createdTo,
			String summaryFilter, Timestamp longRunningBefore, int offset, int limit) throws HpcException {
		if (offset < 0 || limit < 1) {
			throw new HpcException("Invalid dashboard page offset or limit", HpcErrorType.INVALID_REQUEST_INPUT);
		}
		validateDashboardSummaryFilter(summaryFilter, longRunningBefore);
		if (!dashboardCategoryMatches(active, summaryFilter)) {
			return List.of();
		}
		try {
			List<Object> parameters = new ArrayList<>();
			String columns = DASHBOARD_TASK_COLUMNS + (active ? "TASK.STATUS, TASK.IN_PROCESS, TASK.PERCENT_COMPLETE, "
					: DASHBOARD_RESULT_LOCATION_COLUMNS + "TASK.RESULT, TASK.COMPLETED, TASK.MESSAGE, ");
			StringBuilder sql = new StringBuilder("with paged_tasks as (select ").append(columns)
					.append("TASK.DATA_SIZE from ").append(active ? "HPC_DATA_MIGRATION_TASK" : "HPC_DATA_MIGRATION_TASK_RESULT")
					.append(" TASK where TASK.PARENT_ID is null");
			if (active) {
				sql.append(" and not exists (select 1 from HPC_DATA_MIGRATION_TASK_RESULT RESULT where RESULT.ID = TASK.ID)");
			}
			appendDashboardTaskFilters(sql, parameters, active, userId, type, statusOrResult, configurationId,
					createdFrom, createdTo);
			appendDashboardCategoryFilter(sql, parameters, active, summaryFilter, longRunningBefore);
			sql.append(" order by TASK.CREATED desc, TASK.ID desc offset ? rows fetch next ? rows only");
			sql.append(DASHBOARD_PAGE_SIZES_SQL.formatted(DASHBOARD_FILE_TYPES,
					userId != null ? " and CHILD.USER_ID = TASK.USER_ID" : "", columns));
			parameters.add(offset);
			parameters.add(limit);
			return jdbcTemplate.query(sql.toString(), dashboardMigrationTaskRowMapper(active), parameters.toArray());
		} catch (DataAccessException e) {
			throw new HpcException("Failed to query dashboard migration tasks: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public int countDashboardMigrationTasks(boolean active, String userId, String type, String statusOrResult,
			String configurationId, Timestamp createdFrom, Timestamp createdTo) throws HpcException {
		return countDashboardMigrationTasks(active, userId, type, statusOrResult, configurationId, createdFrom,
				createdTo, null, null);
	}

	@Override
	public int countDashboardMigrationTasks(boolean active, String userId, String type, String statusOrResult,
			String configurationId, Timestamp createdFrom, Timestamp createdTo, String summaryFilter,
			Timestamp longRunningBefore) throws HpcException {
		validateDashboardSummaryFilter(summaryFilter, longRunningBefore);
		if (!dashboardCategoryMatches(active, summaryFilter)) {
			return 0;
		}
		try {
			List<Object> parameters = new ArrayList<>();
			StringBuilder sql = new StringBuilder(active
					? "select count(*) from HPC_DATA_MIGRATION_TASK TASK where TASK.PARENT_ID is null "
							+ "and not exists (select 1 from HPC_DATA_MIGRATION_TASK_RESULT RESULT "
							+ "where RESULT.ID = TASK.ID)"
					: "select count(*) from HPC_DATA_MIGRATION_TASK_RESULT TASK where TASK.PARENT_ID is null");
			appendDashboardTaskFilters(sql, parameters, active, userId, type, statusOrResult, configurationId,
					createdFrom, createdTo);
			appendDashboardCategoryFilter(sql, parameters, active, summaryFilter, longRunningBefore);
			Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class, parameters.toArray());
			return count != null ? count : 0;
		} catch (DataAccessException e) {
			throw new HpcException("Failed to count dashboard migration tasks: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public Map<String, Integer> getDashboardMigrationTaskSummaryCounts(String userId, String type,
			String statusOrResult, String configurationId, Timestamp createdFrom, Timestamp createdTo,
			Timestamp longRunningBefore) throws HpcException {
		validateDashboardSummaryFilter("long-running", longRunningBefore);
		try {
			List<Object> parameters = new ArrayList<>();
			StringBuilder sql = new StringBuilder("select ");
			appendDashboardSummaryCount(sql, parameters, false, "TASK.RESULT in ('COMPLETED', "
					+ "'COMPLETED_IGNORED_ITEMS')", "COMPLETED_COUNT", userId, type, statusOrResult,
					configurationId, createdFrom, createdTo, null);
			sql.append(", ");
			appendDashboardSummaryCount(sql, parameters, false, "TASK.RESULT = 'FAILED'", "FAILED_COUNT",
					userId, type, statusOrResult, configurationId, createdFrom, createdTo, null);
			sql.append(", ");
			appendDashboardSummaryCount(sql, parameters, true,
					"TASK.STATUS in ('RECEIVED', 'AUTO_TIERING_RECEIVED', 'IN_PROGRESS') "
							+ "and TASK.CREATED <= ?",
					"LONG_RUNNING_COUNT", userId, type, statusOrResult, configurationId, createdFrom, createdTo,
					longRunningBefore);
			sql.append(" from dual");

			return jdbcTemplate.queryForObject(sql.toString(), (rs, rowNum) -> Map.of(
					"completed", rs.getInt("COMPLETED_COUNT"),
					"failed", rs.getInt("FAILED_COUNT"),
					"long-running", rs.getInt("LONG_RUNNING_COUNT")), parameters.toArray());
		} catch (DataAccessException e) {
			throw new HpcException("Failed to count dashboard migration task summary: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public HpcDataMigrationTaskStatus getDashboardMigrationTask(String taskId, String userId) throws HpcException {
		String predicate = "TASK.ID = ? and TASK.PARENT_ID is null";
		try {
			return jdbcTemplate.queryForObject(getDashboardDetailRows(predicate, userId),
					(rs, rowNum) -> dashboardMigrationTaskRowMapper(rs.getBoolean("ACTIVE")).mapRow(rs, rowNum),
					getDashboardDetailParameters(taskId, userId).toArray());
		} catch (EmptyResultDataAccessException e) {
			return null;
		} catch (DataAccessException e) {
			throw new HpcException("Failed to query migration task details", HpcErrorType.DATABASE_ERROR,
					HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public HpcMigrationTaskFiles getDashboardMigrationTaskFiles(String taskId, String userId, int offset, int limit)
			throws HpcException {
		String predicate = "TASK.PARENT_ID = ? and TASK.TYPE in " + DASHBOARD_FILE_TYPES;
		String sql = "with files as (" + getDashboardDetailRows(predicate, userId) + ")\n" + DASHBOARD_FILE_PAGE_SQL;
		List<Object> parameters = getDashboardDetailParameters(taskId, userId);
		parameters.add(offset);
		parameters.add(limit);
		try {
			HpcMigrationTaskFiles files = new HpcMigrationTaskFiles();
			jdbcTemplate.query(sql, rs -> {
				files.setTotalCount(rs.getInt("TOTAL_COUNT"));
				long totalSize = rs.getLong("TOTAL_MIGRATED_BYTES");
				files.setTotalMigratedBytes(rs.wasNull() ? null : totalSize);
				files.setSuccessfulItemCount(rs.getInt("SUCCESSFUL_ITEM_COUNT"));
				if (rs.getString("ID") != null) {
					files.getFiles().add(dashboardMigrationTaskRowMapper(rs.getBoolean("ACTIVE")).mapRow(rs, 0));
				}
			}, parameters.toArray());
			return files;
		} catch (DataAccessException e) {
			throw new HpcException("Failed to query migration task files", HpcErrorType.DATABASE_ERROR,
					HpcIntegratedSystem.ORACLE, e);
		}
	}

	

	@Override
	public void upsertDataMigrationTask(HpcDataMigrationTask dataMigrationTask) throws HpcException {
		try {
			if (StringUtils.isEmpty(dataMigrationTask.getId())) {
				dataMigrationTask.setId(UUID.randomUUID().toString());
			}

			String dataObjectPaths = !dataMigrationTask.getDataObjectPaths().isEmpty()
					? toPathsString(dataMigrationTask.getDataObjectPaths())
					: null;
			String collectionPaths = !dataMigrationTask.getCollectionPaths().isEmpty()
					? toPathsString(dataMigrationTask.getCollectionPaths())
					: null;

			String fromS3ArchiveLocationFileContainerId = null, fromS3ArchiveLocationFileId = null;
			if(dataMigrationTask.getFromS3ArchiveLocation() != null) {
				fromS3ArchiveLocationFileContainerId = dataMigrationTask.getFromS3ArchiveLocation().getFileContainerId();
				fromS3ArchiveLocationFileId = dataMigrationTask.getFromS3ArchiveLocation().getFileId();
			}

			jdbcTemplate.update(UPSERT_DATA_MIGRATION_TASK_SQL, dataMigrationTask.getId(),
					dataMigrationTask.getParentId(), dataMigrationTask.getUserId(), dataMigrationTask.getPath(),
					dataMigrationTask.getConfigurationId(), dataMigrationTask.getFromS3ArchiveConfigurationId(),
					dataMigrationTask.getToS3ArchiveConfigurationId(), dataMigrationTask.getType().value(),
					dataMigrationTask.getStatus().value(), dataMigrationTask.getCreated(),
					dataMigrationTask.getAlignArchivePath(), dataMigrationTask.getSize(),
					dataMigrationTask.getPercentComplete(), dataMigrationTask.getServerId(),
					dataMigrationTask.getRetryTaskId(), dataMigrationTask.getRetryUserId(),
					dataMigrationTask.getRetryFailedItemsOnly(),
					dataMigrationTask.getMetadataFromArchiveFileContainerId(),
					dataMigrationTask.getMetadataToArchiveFileContainerId(),
					dataMigrationTask.getMetadataArchiveFileIdPattern(),
					fromS3ArchiveLocationFileContainerId, fromS3ArchiveLocationFileId,
					dataMigrationTask.getId(),
					dataMigrationTask.getParentId(), dataMigrationTask.getUserId(), dataMigrationTask.getPath(),
					dataMigrationTask.getConfigurationId(), dataMigrationTask.getFromS3ArchiveConfigurationId(),
					dataMigrationTask.getToS3ArchiveConfigurationId(), dataMigrationTask.getType().value(),
					dataMigrationTask.getStatus().value(), dataMigrationTask.getCreated(),
					dataMigrationTask.getAlignArchivePath(), dataMigrationTask.getSize(),
					dataMigrationTask.getPercentComplete(), dataMigrationTask.getServerId(),
					dataMigrationTask.getRetryTaskId(), dataMigrationTask.getRetryUserId(),
					dataMigrationTask.getRetryFailedItemsOnly(),
					dataMigrationTask.getMetadataFromArchiveFileContainerId(),
					dataMigrationTask.getMetadataToArchiveFileContainerId(),
					dataMigrationTask.getMetadataArchiveFileIdPattern(),
					fromS3ArchiveLocationFileContainerId, fromS3ArchiveLocationFileId);

			jdbcTemplate.update(UPDATE_DATA_MIGRATION_TASK_CLOBS_SQL,
					new Object[] { new SqlLobValue(dataObjectPaths, lobHandler),
							new SqlLobValue(collectionPaths, lobHandler), dataMigrationTask.getId() },
					new int[] { Types.CLOB, Types.CLOB, Types.VARCHAR });

		} catch (DataAccessException e) {
			throw new HpcException("Failed to upsert a data migration task: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public List<HpcDataMigrationTask> getDataMigrationTasks(HpcDataMigrationStatus status, HpcDataMigrationType type,
			String serverId) throws HpcException {
		try {
			return jdbcTemplate.query(GET_DATA_MIGRATION_TASKS_SQL, dataMigrationTaskRowMapper, status.value(),
					type.value(), serverId);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get data migration tasks: " + e.getMessage(), HpcErrorType.DATABASE_ERROR,
					HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public List<HpcDataMigrationTask> getUnassignedDataMigrationTasks() throws HpcException {
		try {
			return jdbcTemplate.query(GET_UNASSIGNED_DATA_MIGRATION_TASKS_SQL, dataMigrationTaskRowMapper);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get unassigned data migration tasks: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public List<HpcDataMigrationTask> getActiveDataMigrationTasks(HpcDataMigrationType type, String configurationId)
			throws HpcException {
		try {
			return jdbcTemplate.query(GET_ACTIVE_DATA_MIGRATION_TASKS_SQL, dataMigrationTaskRowMapper, type.value(),
					configurationId);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get active data migration tasks: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public List<HpcDataMigrationTask> getDataObjectMigrationTasks(String collectionMigrationTaskId)
			throws HpcException {
		try {
			return jdbcTemplate.query(GET_DATA_OBJECT_MIGRATION_TASKS_SQL, dataMigrationTaskRowMapper,
					collectionMigrationTaskId);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get a data object migration tasks: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public HpcDataMigrationTask getDataObjectMigrationTask(String collectionMigrationTaskId, String path)
			throws HpcException {
		try {
			return jdbcTemplate.queryForObject(GET_DATA_OBJECT_MIGRATION_TASK_BY_PARENT_AND_PATH_SQL,
					dataMigrationTaskRowMapper, collectionMigrationTaskId, path);

		} catch (IncorrectResultSizeDataAccessException irse) {
			return null;

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get a data object migration task: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	public HpcDataMigrationTask getDataMigrationTask(String id, HpcDataMigrationType type) throws HpcException {
		try {
			return jdbcTemplate.queryForObject(GET_DATA_MIGRATION_TASK_SQL, dataMigrationTaskRowMapper, id,
					type.value());

		} catch (IncorrectResultSizeDataAccessException irse) {
			return null;

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get a data migration task: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public String getDataObjectMigrationTaskResultId(String collectionMigrationTaskId, String path)
			throws HpcException {
		try {
			return jdbcTemplate.queryForObject(GET_DATA_OBJECT_MIGRATION_TASK_RESULT_ID_SQL, String.class,
					collectionMigrationTaskId, path);

		} catch (IncorrectResultSizeDataAccessException irse) {
			return null;

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get a data object migration task result: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	public HpcDataMigrationTaskResult getDataMigrationTaskResult(String id, HpcDataMigrationType type)
			throws HpcException {
		try {
			return jdbcTemplate.queryForObject(GET_DATA_MIGRATION_TASK_RESULT_SQL, dataMigrationTaskResultRowMapper, id,
					type.value());

		} catch (IncorrectResultSizeDataAccessException irse) {
			return null;

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get a data object migration task result ID: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public List<HpcDataMigrationTaskResult> getDataMigrationResults(String parentId, HpcDataMigrationResult result)
			throws HpcException {
		try {
			return jdbcTemplate.query(GET_DATA_MIGRATION_TASK_RESULTS_SQL, dataMigrationTaskResultRowMapper, parentId,
					result.value());

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get a data object migration task result ID: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public void deleteDataMigrationTask(String id) throws HpcException {
		try {
			jdbcTemplate.update(DELETE_DATA_MIGRATION_TASK_SQL, id);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to delete a data migration task: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public void upsertDataMigrationTaskResult(HpcDataMigrationTask dataMigrationTask, Calendar completed,
			HpcDataMigrationResult result, String message) throws HpcException {
		HpcFileLocation fromS3ArchiveLocation = Optional.ofNullable(dataMigrationTask.getFromS3ArchiveLocation())
				.orElse(new HpcFileLocation());
		HpcFileLocation toS3ArchiveLocation = Optional.ofNullable(dataMigrationTask.getToS3ArchiveLocation())
				.orElse(new HpcFileLocation());

		String dataObjectPaths = !dataMigrationTask.getDataObjectPaths().isEmpty()
				? toPathsString(dataMigrationTask.getDataObjectPaths())
				: null;
		String collectionPaths = !dataMigrationTask.getCollectionPaths().isEmpty()
				? toPathsString(dataMigrationTask.getCollectionPaths())
				: null;

		try {
			jdbcTemplate.update(UPSERT_DATA_MIGRATION_TASK_RESULT_SQL, dataMigrationTask.getId(),
					dataMigrationTask.getParentId(), dataMigrationTask.getUserId(), dataMigrationTask.getPath(),
					dataMigrationTask.getConfigurationId(), dataMigrationTask.getFromS3ArchiveConfigurationId(),
					dataMigrationTask.getToS3ArchiveConfigurationId(), dataMigrationTask.getType().value(),
					result.value(), dataMigrationTask.getCreated(), completed, message,
					fromS3ArchiveLocation.getFileContainerId(), fromS3ArchiveLocation.getFileId(),
					toS3ArchiveLocation.getFileContainerId(), toS3ArchiveLocation.getFileId(),
					dataMigrationTask.getServerId(), dataMigrationTask.getAlignArchivePath(),
					dataMigrationTask.getSize(), dataMigrationTask.getRetryTaskId(), dataMigrationTask.getRetryUserId(),
					dataMigrationTask.getMetadataFromArchiveFileContainerId(),
					dataMigrationTask.getMetadataToArchiveFileContainerId(),
					dataMigrationTask.getMetadataArchiveFileIdPattern(),
					dataMigrationTask.getId(),
					dataMigrationTask.getParentId(), dataMigrationTask.getUserId(), dataMigrationTask.getPath(),
					dataMigrationTask.getConfigurationId(), dataMigrationTask.getFromS3ArchiveConfigurationId(),
					dataMigrationTask.getToS3ArchiveConfigurationId(), dataMigrationTask.getType().value(),
					result.value(), dataMigrationTask.getCreated(), completed, message,
					fromS3ArchiveLocation.getFileContainerId(), fromS3ArchiveLocation.getFileId(),
					toS3ArchiveLocation.getFileContainerId(), toS3ArchiveLocation.getFileId(),
					dataMigrationTask.getServerId(), dataMigrationTask.getAlignArchivePath(),
					dataMigrationTask.getSize(), dataMigrationTask.getRetryTaskId(), dataMigrationTask.getRetryUserId(),
					dataMigrationTask.getMetadataFromArchiveFileContainerId(),
					dataMigrationTask.getMetadataToArchiveFileContainerId(),
					dataMigrationTask.getMetadataArchiveFileIdPattern());

			logger.info("upserted result[{}]: {} {}-{}", dataMigrationTask.getType(), dataMigrationTask.getId(),
					result.value(), message);

			jdbcTemplate.update(UPDATE_DATA_MIGRATION_TASK_RESULT_CLOBS_SQL,
					new Object[] { new SqlLobValue(dataObjectPaths, lobHandler),
							new SqlLobValue(collectionPaths, lobHandler), dataMigrationTask.getId() },
					new int[] { Types.CLOB, Types.CLOB, Types.VARCHAR });

			logger.info("updated result CLOB[{}]: {}", dataMigrationTask.getType(), dataMigrationTask.getId());

		} catch (DataAccessException e) {
			throw new HpcException("Failed to upsert a data migration task result: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);

		} catch (Exception e) {
			throw new HpcException("Failed to upsert a data migration task result: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public void setDataMigrationTasksStatus(HpcDataMigrationStatus fromStatus, boolean inProcess, String serverId,
			int percentComplete, HpcDataMigrationStatus toStatus) throws HpcException {
		try {
			jdbcTemplate.update(SET_DATA_MIGRATION_TASKS_STATUS_SQL, toStatus.value(), inProcess, percentComplete,
					fromStatus.value(), serverId);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to update data migration tasks status: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public Map<HpcDataMigrationResult, Integer> getCollectionMigrationResultCount(String collectionMigrationTaskId)
			throws HpcException {
		try {
			Map<HpcDataMigrationResult, Integer> resultsCountMap = new EnumMap<>(HpcDataMigrationResult.class);
			jdbcTemplate
					.query(GET_COLLECTION_MIGRATION_RESULT_COUNT_SQL, collectionMigrationResultCountRowMapper,
							collectionMigrationTaskId)
					.forEach(resultCount -> resultsCountMap.put(resultCount.getKey(), resultCount.getValue()));

			return resultsCountMap;

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get a collection migration result count: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public boolean setDataMigrationTaskInProcess(String id, boolean inProcess) throws HpcException {
		try {
			return jdbcTemplate.update(SET_MIGRATION_TASK_IN_PROCESS_SQL, inProcess, id, inProcess) > 0;

		} catch (DataAccessException e) {
			throw new HpcException("Failed to set a data migration task w/ in-process value: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public void setDataMigrationTaskServerId(String id, String serverId) throws HpcException {
		try {
			jdbcTemplate.update(SET_MIGRATION_TASK_SERVER_ID_SQL, serverId, false, id);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to set a data migration task w/ server-id value: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public void updateBulkDataMigrationTaskPercentComplete(String id) throws HpcException {
		try {
			jdbcTemplate.update(UPDATE_BULK_MIGRATION_TASK_PERCENT_COMPLETE_SQL, id, id, id,
					HpcDataMigrationStatus.IN_PROGRESS.value(), HpcDataMigrationType.DATA_OBJECT.value());

		} catch (DataAccessException e) {
			throw new HpcException("Failed to update bulk data migration percent complete: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public int cleanupDataMigrationTasks() throws HpcException {
		try {
			return jdbcTemplate.update(CLEANUP_DATA_MIGRATION_TASKS_SQL);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to cleanup a data migration tasks: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}
	
	@Override
	public List<HpcStagedMetadataAttribute> getStagedMetadataAttributes() throws HpcException {
		try {
			return jdbcTemplate.query(GET_STAGED_METADATA_ATTRIBUTES_SQL, stagedMetadataAttributesRowMapper);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get staged metadata attributes: " + e.getMessage(), HpcErrorType.DATABASE_ERROR,
					HpcIntegratedSystem.ORACLE, e);
		}
	}
	
	@Override
	public boolean claimStagedMetadataAttribute(HpcStagedMetadataAttribute stagedMetadataAttribute)
			throws HpcException {
		try {
			return jdbcTemplate.update(CLAIM_STAGED_METADATA_ATTRIBUTE_SQL, stagedMetadataAttribute.getPath(),
					stagedMetadataAttribute.getAttribute()) > 0;

		} catch (DataAccessException e) {
			throw new HpcException("Failed to claim staged metadata attribute: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	@Transactional
	public int cleanupStagedMetadataAttribute(HpcStagedMetadataAttribute stagedMetadataAttribute) throws HpcException {
		try {
			jdbcTemplate.update(INSERT_MIGRATED_METADATA_ATTRIBUTE_SQL, stagedMetadataAttribute.getPath(), stagedMetadataAttribute.getAttribute(),
					stagedMetadataAttribute.getValue(), Calendar.getInstance());

			return jdbcTemplate.update(CLEANUP_STAGED_METADATA_ATTRIBUTE_SQL, stagedMetadataAttribute.getPath(), stagedMetadataAttribute.getAttribute());

		} catch (DataAccessException e) {
			throw new HpcException("Failed to cleanup staged metadata attribute: " + e.getMessage(), HpcErrorType.DATABASE_ERROR,
					HpcIntegratedSystem.ORACLE, e);
		}
	}
	
	@Override
	public void resetStagedMetadataAttribute() throws HpcException {
		try {
			jdbcTemplate.update(RESET_STAGED_METADATA_ATTRIBUTE_SQL);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to reset in process staged metadata attribute: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}
	
	// ---------------------------------------------------------------------//
    // Helper Methods
    // ---------------------------------------------------------------------//

	/**
	 * Dashboard detail rows query for both active and completed tasks.
	 * 
	 * @param predicate the where clause predicate to filter the tasks
	 * @param userId the user ID to filter the tasks (optional)
	 * @return
	 */
	private String getDashboardDetailRows(String predicate, String userId) {
      String where = " where " + predicate + (userId != null ? " and TASK.USER_ID = ?" : "");
      return "select " + DASHBOARD_TASK_COLUMNS + DASHBOARD_RESULT_LOCATION_COLUMNS
              + "TASK.DATA_SIZE, 0 as ACTIVE, null as STATUS, TASK.RESULT, TASK.COMPLETED, TASK.MESSAGE, "
              + "null as IN_PROCESS, null as PERCENT_COMPLETE from HPC_DATA_MIGRATION_TASK_RESULT TASK" + where
              + " union all select " + DASHBOARD_TASK_COLUMNS
              + "null, null, "
              + "TASK.DATA_SIZE, 1, TASK.STATUS, null, null, null, TASK.IN_PROCESS, TASK.PERCENT_COMPLETE "
              + "from HPC_DATA_MIGRATION_TASK TASK" + where
              + " and not exists (select 1 from HPC_DATA_MIGRATION_TASK_RESULT RESULT where RESULT.ID = TASK.ID)";
  }

  /**
   *  Dashboard detail query parameters for both active and completed tasks.
   *  
   * @param taskId the task ID to filter the tasks
   * @param userId the user ID to filter the tasks (optional)
   * @return
   */
  private List<Object> getDashboardDetailParameters(String taskId, String userId) {
      List<Object> parameters = new ArrayList<>();
      for (int arm = 0; arm < 2; arm++) {
          parameters.add(taskId);
          if (userId != null) {
              parameters.add(userId);
          }
      }
      return parameters;
  }

  /**
   * Append dashboard task filters to the SQL query based on the provided parameters.
   * 
   * @param sql the SQL query builder
   * @param parameters the list of parameters for the SQL query
   * @param active a boolean indicating whether to filter for active tasks or completed tasks
   * @param userId the user ID to filter the tasks (optional)
   * @param type the task type to filter the tasks (optional)
   * @param statusOrResult the task status or result to filter the tasks (optional)
   * @param configurationId the configuration ID to filter the tasks (optional)
   * @param createdFrom the timestamp to filter tasks created after this time (optional)
   * @param createdTo the timestamp to filter tasks created before this time (optional)
   */
  private void appendDashboardTaskFilters(StringBuilder sql, List<Object> parameters, boolean active, String userId,
          String type, String statusOrResult, String configurationId, Timestamp createdFrom, Timestamp createdTo) {
      if (userId != null) {
          sql.append(" and TASK.USER_ID = ?");
          parameters.add(userId);
      }
      if (type != null) {
          sql.append(" and TASK.TYPE = ?");
          parameters.add(type);
      }
      if (statusOrResult != null) {
          sql.append(active ? " and TASK.STATUS = ?" : " and TASK.RESULT = ?");
          parameters.add(statusOrResult);
      }
      if (configurationId != null) {
          sql.append(" and TASK.CONFIGURATION_ID = ?");
          parameters.add(configurationId);
      }
      if (createdFrom != null) {
          sql.append(" and TASK.CREATED >= ?");
          parameters.add(createdFrom);
      }
      if (createdTo != null) {
          sql.append(" and TASK.CREATED < ?");
          parameters.add(createdTo);
      }
  }

  /**
   * Validate the dashboard summary filter and long-running cutoff timestamp.
   * 
   * @param summaryFilter the summary filter to validate
   * @param longRunningBefore the long-running cutoff timestamp to validate (required if summaryFilter is "long-running")
   * @throws HpcException if the summary filter is invalid or if the long-running cutoff timestamp is required but not provided
   */
  private void validateDashboardSummaryFilter(String summaryFilter, Timestamp longRunningBefore)
          throws HpcException {
      if (summaryFilter != null && !"all".equals(summaryFilter) && !"completed".equals(summaryFilter)
              && !"failed".equals(summaryFilter) && !"long-running".equals(summaryFilter)) {
          throw new HpcException("Unknown migration task summary filter: " + summaryFilter,
                  HpcErrorType.INVALID_REQUEST_INPUT);
      }
      if ("long-running".equals(summaryFilter) && longRunningBefore == null) {
          throw new HpcException("Long-running migration task filter requires a creation-time cutoff",
                  HpcErrorType.INVALID_REQUEST_INPUT);
      }
  }

  /**
   * Check if the dashboard category matches the provided summary filter.
   * 
   * @param active a boolean indicating whether to filter for active tasks or completed tasks
   * @param summaryFilter the summary filter to check against
   * @return
   */
  private boolean dashboardCategoryMatches(boolean active, String summaryFilter) {
      if (summaryFilter == null || "all".equals(summaryFilter)) {
          return true;
      }
      return active == "long-running".equals(summaryFilter);
  }

  /**
   * Append the dashboard category filter to the SQL query based on the provided summary filter.
   * 
   * @param sql the SQL query builder
   * @param parameters the list of parameters for the SQL query
   * @param active a boolean indicating whether to filter for active tasks or completed tasks
   * @param summaryFilter the summary filter to apply to the SQL query
   * @param longRunningBefore the long-running cutoff timestamp to filter tasks created before this time
   *        (required if summaryFilter is "long-running")
   */
  private void appendDashboardCategoryFilter(StringBuilder sql, List<Object> parameters, boolean active,
          String summaryFilter, Timestamp longRunningBefore) {
      if ("completed".equals(summaryFilter)) {
          sql.append(" and TASK.RESULT in ('COMPLETED', 'COMPLETED_IGNORED_ITEMS')");
      } else if ("failed".equals(summaryFilter)) {
          sql.append(" and TASK.RESULT = 'FAILED'");
      } else if ("long-running".equals(summaryFilter)) {
          sql.append(" and TASK.STATUS in ('RECEIVED', 'AUTO_TIERING_RECEIVED', 'IN_PROGRESS') "
                  + "and TASK.CREATED <= ?");
          parameters.add(longRunningBefore);
      }
  }

  /**
   * Append the dashboard summary count query to the SQL query builder based on the provided parameters.
   * 
   * @param sql the SQL query builder
   * @param parameters the list of parameters for the SQL query
   * @param active a boolean indicating whether to filter for active tasks or completed tasks
   * @param categoryPredicate a string representing the category predicate to filter the tasks
   * @param alias a string representing the alias for the summary count in the SQL query
   * @param userId the user ID to filter the tasks (optional)
   * @param type the task type to filter the tasks (optional)
   * @param statusOrResult the task status or result to filter the tasks (optional)
   * @param configurationId the configuration ID to filter the tasks (optional)
   * @param createdFrom the timestamp to filter tasks created after this time (optional)
   * @param createdTo the timestamp to filter tasks created before this time (optional)
   * @param longRunningBefore the long-running cutoff timestamp to filter tasks created before this time 
   *        (optional, required if summaryFilter is "long-running")
   */
  private void appendDashboardSummaryCount(StringBuilder sql, List<Object> parameters, boolean active,
          String categoryPredicate, String alias, String userId, String type, String statusOrResult,
          String configurationId, Timestamp createdFrom, Timestamp createdTo, Timestamp longRunningBefore) {
      sql.append("(select count(*) from ")
              .append(active ? "HPC_DATA_MIGRATION_TASK" : "HPC_DATA_MIGRATION_TASK_RESULT")
              .append(" TASK where TASK.PARENT_ID is null");
      if (active) {
          sql.append(" and not exists (select 1 from HPC_DATA_MIGRATION_TASK_RESULT RESULT "
                  + "where RESULT.ID = TASK.ID)");
      }
      sql.append(" and ").append(categoryPredicate);
      if (longRunningBefore != null) {
          parameters.add(longRunningBefore);
      }
      appendDashboardTaskFilters(sql, parameters, active, userId, type, statusOrResult, configurationId,
              createdFrom, createdTo);
      sql.append(") ").append(alias);
  }
}
