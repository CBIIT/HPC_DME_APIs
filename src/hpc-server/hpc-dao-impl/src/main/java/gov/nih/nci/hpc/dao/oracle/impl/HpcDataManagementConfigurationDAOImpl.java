/**
 * HpcDataManagementConfigurationDAOImpl.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.oracle.impl;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import gov.nih.nci.hpc.dao.HpcDataManagementConfigurationDAO;
import gov.nih.nci.hpc.domain.datamanagement.HpcAutoTieringSearchSource;
import gov.nih.nci.hpc.domain.datamanagement.HpcDataHierarchy;
import gov.nih.nci.hpc.domain.datatransfer.HpcArchive;
import gov.nih.nci.hpc.domain.datatransfer.HpcArchiveType;
import gov.nih.nci.hpc.domain.datatransfer.HpcFileLocation;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataValidationRule;
import gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration;
import gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration;
import gov.nih.nci.hpc.domain.model.HpcDistinguishedNameSearch;
import gov.nih.nci.hpc.domain.model.HpcStorageRecoveryConfiguration;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * HPC Data Management Configuration DAO Implementation.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcDataManagementConfigurationDAOImpl implements HpcDataManagementConfigurationDAO {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// SQL Queries.
	private static final String GET_DATA_MANAGEMENT_CONFIGURATIONS_SQL = "select * from HPC_DATA_MANAGEMENT_CONFIGURATION";
	private static final String UPDATE_DATA_MANAGEMENT_MODEL_SQL = "update HPC_DATA_MANAGEMENT_CONFIGURATION set DATA_HIERARCHY = ?, COLLECTION_METADATA_VALIDATION_RULES = ?, DATA_OBJECT_METADATA_VALIDATION_RULES = ? where BASE_PATH = ?";
	private static final String GET_S3_ARCHIVE_CONFIGURATIONS_SQL = "select * from HPC_S3_ARCHIVE_CONFIGURATION";
	private static final String GET_DISTINGUISHED_NAME_SEARCH_SQL = "select * from HPC_DISTINGUISHED_NAME_SEARCH";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The Spring JDBC Template instance.
      @Autowired
      @Qualifier("hpcOracleJdbcTemplate")
      private JdbcTemplate jdbcTemplate = null;

	// Encryptor.
	@Autowired
	HpcEncryptor encryptor = null;

	// HpcDataManagementConfiguration Table to Object mapper.
	private RowMapper<HpcDataManagementConfiguration> dataManagementConfigurationRowMapper = (rs, rowNum) -> {
		HpcDataManagementConfiguration dataManagementConfiguration = new HpcDataManagementConfiguration();
		dataManagementConfiguration.setId(rs.getString("ID"));
		dataManagementConfiguration.setBasePath(rs.getString("BASE_PATH"));
		dataManagementConfiguration.setDoc(rs.getString("DOC"));
		dataManagementConfiguration.setS3UploadConfigurationId(rs.getString("S3_UPLOAD_ARCHIVE_CONFIGURATION_ID"));
		dataManagementConfiguration
				.setS3DefaultDownloadConfigurationId(rs.getString("S3_DEFAULT_DOWNLOAD_ARCHIVE_CONFIGURATION_ID"));
		dataManagementConfiguration
				.setS3AutoTieringConfigurationId(rs.getString("S3_AUTO_TIERING_ARCHIVE_CONFIGURATION_ID"));
		dataManagementConfiguration.setCreateArchiveMetadata(rs.getBoolean("CREATE_ARCHIVE_METADATA"));
		dataManagementConfiguration.setRegistrationEventWithDownloadRequestURL(
				rs.getBoolean("REGISTRATION_EVENT_WITH_DOWNLOAD_REQUEST_URL"));
		dataManagementConfiguration.setDeletionAllowed(rs.getBoolean("DELETION_ALLOWED_AFTER_90_DAYS"));
		dataManagementConfiguration.setRestrictMetadata(rs.getBoolean("RESTRICT_METADATA"));
		dataManagementConfiguration.setRestrictDataOwner(rs.getBoolean("RESTRICT_DATA_OWNER"));

		// Map the Globus configuration.
		HpcDataTransferConfiguration globusConfiguration = new HpcDataTransferConfiguration();
		globusConfiguration.setUrlOrRegion(rs.getString("GLOBUS_URL"));
		globusConfiguration.setEncryptedTransfer(rs.getBoolean("GLOBUS_ENCRYPTED_TRANSFER"));
		globusConfiguration.setHyperfileArchive(rs.getBoolean("GLOBUS_HYPERFILE_ARCHIVE"));

		HpcArchive globusBaseArchiveDestination = new HpcArchive();
		HpcFileLocation globusArchiveLocation = new HpcFileLocation();
		globusArchiveLocation.setFileContainerId(rs.getString("GLOBUS_ARCHIVE_ENDPOINT"));
		globusArchiveLocation.setFileId(rs.getString("GLOBUS_ARCHIVE_PATH"));
		globusBaseArchiveDestination.setFileLocation(globusArchiveLocation);
		globusBaseArchiveDestination.setType(HpcArchiveType.fromValue(rs.getString("GLOBUS_ARCHIVE_TYPE")));
		globusBaseArchiveDestination.setDirectory(rs.getString("GLOBUS_ARCHIVE_DIRECTORY"));
		globusConfiguration.setBaseArchiveDestination(globusBaseArchiveDestination);

		HpcArchive globusBaseDownloadSource = new HpcArchive();
		HpcFileLocation globusDownloadLocation = new HpcFileLocation();
		globusDownloadLocation.setFileContainerId(rs.getString("GLOBUS_DOWNLOAD_ENDPOINT"));
		globusDownloadLocation.setFileId(rs.getString("GLOBUS_DOWNLOAD_PATH"));
		globusBaseDownloadSource.setFileLocation(globusDownloadLocation);
		globusBaseDownloadSource.setDirectory(rs.getString("GLOBUS_DOWNLOAD_DIRECTORY"));
		globusConfiguration.setBaseDownloadSource(globusBaseDownloadSource);

		dataManagementConfiguration.setGlobusConfiguration(globusConfiguration);

		try {
			dataManagementConfiguration.setDataHierarchy(getDataHierarchyFromJSONStr(rs.getString("DATA_HIERARCHY")));
			dataManagementConfiguration.getCollectionMetadataValidationRules().addAll(
					getMetadataValidationRulesFromJSONStr(rs.getString("COLLECTION_METADATA_VALIDATION_RULES")));
			dataManagementConfiguration.getDataObjectMetadataValidationRules().addAll(
					getMetadataValidationRulesFromJSONStr(rs.getString("DATA_OBJECT_METADATA_VALIDATION_RULES")));
			dataManagementConfiguration.setStorageRecoveryConfiguration(
					geStorageRecoveryConfigurationFromJSONStr(rs.getString("STORAGE_RECOVERY_CONFIGURATION")));

		} catch (HpcException e) {
			throw new SQLException(e);
		}

		return dataManagementConfiguration;
	};

	// HpcDataTransferConfiguration Table (HPC_S3_ARCHIVE_CONFIGURATION) to Object
	// mapper.
	private RowMapper<HpcDataTransferConfiguration> dataTransferConfigurationRowMapper = (rs, rowNum) -> {
		// Map the S3 Configuration.
		HpcDataTransferConfiguration s3Configuration = new HpcDataTransferConfiguration();
		s3Configuration.setId(rs.getString("ID"));
		s3Configuration.setArchiveProvider(HpcIntegratedSystem.fromValue(rs.getString("PROVIDER")));
		s3Configuration.setUrlOrRegion(rs.getString("URL_OR_REGION"));
		HpcArchive s3BaseArchiveDestination = new HpcArchive();
		HpcFileLocation s3ArchiveLocation = new HpcFileLocation();
		s3ArchiveLocation.setFileContainerId(rs.getString("BUCKET"));
		s3ArchiveLocation.setFileId(rs.getString("OBJECT_ID"));
		s3BaseArchiveDestination.setFileLocation(s3ArchiveLocation);
		s3BaseArchiveDestination.setType(HpcArchiveType.ARCHIVE);
		s3Configuration.setBaseArchiveDestination(s3BaseArchiveDestination);
		s3Configuration.setUploadRequestURLExpiration(rs.getInt("UPLOAD_REQUEST_URL_EXPIRATION"));
		s3Configuration.setTieringBucket(rs.getString("TIERING_BUCKET"));
		s3Configuration.setTieringProtocol(rs.getString("TIERING_PROTOCOL"));
		s3Configuration.setEncryptionAlgorithm(rs.getString("ENCRYPTION_ALGORITHM"));
		s3Configuration.setEncryptionKey(rs.getString("ENCRYPTION_KEY"));
		s3Configuration.setStorageClass(rs.getString("STORAGE_CLASS"));
		s3Configuration.setDataManagementConfigurationId(rs.getString("DATA_MANAGEMENT_CONFIGURATION_ID"));
		s3Configuration.setExternalStorage(rs.getBoolean("EXTERNAL_STORAGE"));
		s3Configuration.setPosixPath(rs.getString("POSIX_PATH"));
		s3Configuration.setUseS3Listing(rs.getBoolean("USE_S3_LISTING"));
		String autoTieringSearchSourcePath = rs.getString("AUTO_TIERING_SEARCH_SOURCE_PATH");
		if (autoTieringSearchSourcePath != null) {
			if (!autoTieringSearchSourcePath.contains(":")) {
				throw new SQLException(
						"Invalid AUTO_TIERING_SEARCH_SOURCE_PATH value: " + autoTieringSearchSourcePath
								+ ". Expected format: <SOURCE>:<PATH>. Source must be one of: "
								+ java.util.Arrays.toString(HpcAutoTieringSearchSource.values()));
			}
			String[] parts = autoTieringSearchSourcePath.split(":", 2);
			try {
				s3Configuration.setAutoTieringSearchSource(HpcAutoTieringSearchSource.fromValue(parts[0]));
				s3Configuration.setAutoTieringSearchPath(parts[1]);
			} catch (IllegalArgumentException e) {
				throw new SQLException(
						"Invalid AUTO_TIERING_SEARCH_SOURCE_PATH value: " + autoTieringSearchSourcePath
								+ ". Source must be one of: "
								+ java.util.Arrays.toString(HpcAutoTieringSearchSource.values()));
			}
		}
		// Set the inactivity months for auto-tiering query. SQL Null will be set as 0 intentionally.
		s3Configuration.setAutoTieringInactivityMonths(rs.getInt("AUTO_TIERING_INACTIVITY_MONTHS"));
		// Set the archived months for auto-tiering query. SQL Null will be set as 0 intentionally.
		s3Configuration.setAutoTieringArchivedMonths(rs.getInt("AUTO_TIERING_ARCHIVED_MONTHS"));

		return s3Configuration;
	};

	// HpcDistinguishedNameSearch Table (HPC_DISTINGUISHED_NAME_SEARCH) to Object
	// mapper.
	private RowMapper<HpcDistinguishedNameSearch> distinguishedNameSearchRowMapper = (rs, rowNum) -> {
		// Map the S3 Configuration.
		HpcDistinguishedNameSearch distinguishedNameSearch = new HpcDistinguishedNameSearch();
		distinguishedNameSearch.setBasePath(rs.getString("BASE_PATH"));
		distinguishedNameSearch.setUserSearchBase(rs.getString("USER_SEARCH_BASE"));
		distinguishedNameSearch.setGroupSearchBase(rs.getString("GROUP_SEARCH_BASE"));

		return distinguishedNameSearch;
	};

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Constructor for Spring Dependency Injection. */
	private HpcDataManagementConfigurationDAOImpl() {
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	// ---------------------------------------------------------------------//
	// HpcDataManagementConfigDAO Interface Implementation
	// ---------------------------------------------------------------------//

	@Override
	public List<HpcDataManagementConfiguration> getDataManagementConfigurations() throws HpcException {
		try {
			// Get all rows from HPC_DATA_MANAGEMENT_CONFIGUARION.
			return jdbcTemplate.query(GET_DATA_MANAGEMENT_CONFIGURATIONS_SQL, dataManagementConfigurationRowMapper);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get data management configurations: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public List<HpcDataTransferConfiguration> getS3ArchiveConfigurations() throws HpcException {
		try {
			// Get all rows from HPC_S3_ARCHIVE_CONFIGUARION.
			return jdbcTemplate.query(GET_S3_ARCHIVE_CONFIGURATIONS_SQL, dataTransferConfigurationRowMapper);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get S3 Archive configurations: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public List<HpcDistinguishedNameSearch> getDistinguishedNameSearches() throws HpcException {
		try {
			// Get all rows from HPC_DISTINGUISHED_NAME_SEARCH.
			return jdbcTemplate.query(GET_DISTINGUISHED_NAME_SEARCH_SQL, distinguishedNameSearchRowMapper);

		} catch (DataAccessException e) {
			throw new HpcException("Failed to get distinguished name searches: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	@Override
	public void updateDataManagementModel(String basePath, Map<String, String> modelColumnsValues) throws HpcException {
		try {
			int updatedRows = jdbcTemplate.update(UPDATE_DATA_MANAGEMENT_MODEL_SQL, modelColumnsValues.get("dataHierarchy"),
					modelColumnsValues.get("collectionMetadataValidationRules"),
					modelColumnsValues.get("dataObjectMetadataValidationRules"), basePath);
			if (updatedRows == 0) {
				throw new HpcException("No data management configuration found for basePath " + basePath,
						HpcErrorType.INVALID_REQUEST_INPUT);
			}

		} catch (DataAccessException e) {
			throw new HpcException("Failed to update data management model: " + e.getMessage(),
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Verify connection to DB. Called by Spring as init-method.
	 *
	 * @throws HpcException If it failed to connect to the database.
	 */
	@SuppressWarnings("unused")
	private void dbConnect() throws HpcException {
		try {
			jdbcTemplate.getDataSource().getConnection();

		} catch (Exception e) {
			throw new HpcException("Failed to connect to ORACLE DB. Check credentials config",
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e);
		}
	}

	/**
	 * Instantiate a data hierarchy from a string.
	 *
	 * @param dataHierarchyJSONStr The data hierarchy JSON string.
	 * @return HpcDataHierarchy
	 * @throws HpcException If failed to parse JSON.
	 */
	private HpcDataHierarchy getDataHierarchyFromJSONStr(String dataHierarchyJSONStr) throws HpcException {
		if (dataHierarchyJSONStr == null) {
			return null;
		}

		try {
			return dataHierarchyFromJSON((JSONObject) new JSONParser().parse(dataHierarchyJSONStr));

		} catch (Exception e) {
			throw new HpcException("Failed to parse data hierarchy JSON: " + dataHierarchyJSONStr,
					HpcErrorType.DATABASE_ERROR, e);
		}
	}

	/**
	 * Instantiate a HpcDataHierarchy from JSON object.
	 *
	 * @param jsonDataHierarchy The data hierarchy JSON object.
	 * @return HpcDataHierarchy
	 * @throws HpcException If failed to parse the JSON.
	 */
	@SuppressWarnings("unchecked")
	private HpcDataHierarchy dataHierarchyFromJSON(JSONObject jsonDataHierarchy) throws HpcException {
		HpcDataHierarchy dataHierarchy = new HpcDataHierarchy();

		if (!jsonDataHierarchy.containsKey("collectionType")
				|| !jsonDataHierarchy.containsKey("isDataObjectContainer")) {
			throw new HpcException("Invalid Data Hierarchy Definition: " + jsonDataHierarchy,
					HpcErrorType.DATABASE_ERROR);
		}

		dataHierarchy.setCollectionType((String) jsonDataHierarchy.get("collectionType"));
		dataHierarchy.setIsDataObjectContainer((Boolean) jsonDataHierarchy.get("isDataObjectContainer"));

		// Iterate through the sub collections.
		JSONArray jsonSubCollections = (JSONArray) jsonDataHierarchy.get("subCollections");
		if (jsonSubCollections != null) {
			Iterator<JSONObject> subCollectionsIterator = jsonSubCollections.iterator();
			while (subCollectionsIterator.hasNext()) {
				dataHierarchy.getSubCollectionsHierarchies().add(dataHierarchyFromJSON(subCollectionsIterator.next()));
			}
		}

		return dataHierarchy;
	}

	/**
	 * Convert storage recovery configuration into a JSON string.
	 * 
	 * @param compoundMetadataQuery The compound metadata query to convert.
	 * @return A JSON string of the storage recovery configuration.
	 */
	public static String toJSONString(HpcStorageRecoveryConfiguration storageRecoveryConfiguration) {
		if (storageRecoveryConfiguration == null) {
			return null;
		}

		return toJSON(storageRecoveryConfiguration).toJSONString();
	}

	/**
	 * Convert storage recovery configuration into a JSON object.
	 * 
	 * @param compoundMetadataQuery The compound query.
	 * @return A JSON representation of the storage recovery configuration.
	 */
	@SuppressWarnings("unchecked")
	static private JSONObject toJSON(HpcStorageRecoveryConfiguration storageRecoveryConfiguration) {
		JSONObject jsonStorageRecoveryConfiguration = new JSONObject();

		if (storageRecoveryConfiguration == null) {
			return jsonStorageRecoveryConfiguration;
		}

		// Map the expiration days.
		jsonStorageRecoveryConfiguration.put("expirationDays", storageRecoveryConfiguration.getExpirationDays());

		// Map the compound query.
		if (storageRecoveryConfiguration.getCompoundQuery() != null) {
			jsonStorageRecoveryConfiguration.put("compoundQuery",
					HpcUserNamedQueryDAOImpl.toJSON(storageRecoveryConfiguration.getCompoundQuery()));
		}

		return jsonStorageRecoveryConfiguration;
	}

	/**
	 * Instantiate a storage recovery configuration from a string.
	 *
	 * @param storageRecoveryConfigurationJSONStr The data object storage recovery
	 *                                            configuration JSON string.
	 * @return HpcStorageRecoveryConfiguration
	 * @throws HpcException If failed to parse JSON.
	 */
	private HpcStorageRecoveryConfiguration geStorageRecoveryConfigurationFromJSONStr(
			String storageRecoveryConfigurationJSONStr) throws HpcException {
		if (storageRecoveryConfigurationJSONStr == null) {
			return null;
		}

		try {
			return storageArchiveConfigurationFromJSON(
					(JSONObject) new JSONParser().parse(storageRecoveryConfigurationJSONStr));

		} catch (Exception e) {
			throw new HpcException(
					"Failed to parse storage recovery configuration JSON: " + storageRecoveryConfigurationJSONStr,
					HpcErrorType.DATABASE_ERROR, e);
		}
	}

	/**
	 * Instantiate a HpcStorageRecoveryConfiguration from JSON object.
	 *
	 * @param jsonStorageArchiveConfiguration The storage recovery configuration
	 *                                        JSON object.
	 * @return HpcStorageRecoveryConfiguration
	 * @throws HpcException If failed to parse the JSON.
	 */
	private HpcStorageRecoveryConfiguration storageArchiveConfigurationFromJSON(
			JSONObject jsonStorageArchiveConfiguration) throws HpcException {
		HpcStorageRecoveryConfiguration storageArchiveConfiguration = new HpcStorageRecoveryConfiguration();

		if (!jsonStorageArchiveConfiguration.containsKey("expirationDays")) {
			throw new HpcException("Invalid storage archive configuration: " + jsonStorageArchiveConfiguration,
					HpcErrorType.DATABASE_ERROR);
		}

		storageArchiveConfiguration.setExpirationDays((long) jsonStorageArchiveConfiguration.get("expirationDays"));
		if (jsonStorageArchiveConfiguration.containsKey("compoundQuery")) {
			storageArchiveConfiguration.setCompoundQuery(HpcUserNamedQueryDAOImpl
					.fromJSON((JSONObject) jsonStorageArchiveConfiguration.get("compoundQuery")));
		}

		return storageArchiveConfiguration;
	}

	/**
	 * Instantiate metadata validation rules from string.
	 *
	 * @param metadataValidationRulesJSONStr The metadata validation rules JSON
	 *                                       String.
	 * @return a list of metadata validation rules.
	 * @throws HpcException on service failure.
	 */
	private List<HpcMetadataValidationRule> getMetadataValidationRulesFromJSONStr(String metadataValidationRulesJSONStr)
			throws HpcException {
		if (metadataValidationRulesJSONStr == null) {
			return new ArrayList<HpcMetadataValidationRule>();
		}

		try {
			JSONArray jsonMetadataValidationRules = (JSONArray) ((JSONObject) new JSONParser()
					.parse(metadataValidationRulesJSONStr)).get("metadataValidationRules");
			if (jsonMetadataValidationRules == null) {
				throw new HpcException("Empty validation rules", HpcErrorType.DATABASE_ERROR);
			}

			return metadataValidationRulesFromJSON(jsonMetadataValidationRules);

		} catch (Exception e) {
			throw new HpcException("Failed to parse metadata validation rules JSON: " + metadataValidationRulesJSONStr,
					HpcErrorType.DATABASE_ERROR, e);
		}
	}

	/**
	 * Instantiate list metadata validation rules from JSON.
	 *
	 * @param jsonMetadataValidationRules The validation rules JSON array.
	 * @return A collection of metadata validation rules.
	 * @throws HpcException If failed to parse the JSON.
	 */
	@SuppressWarnings("unchecked")
	private List<HpcMetadataValidationRule> metadataValidationRulesFromJSON(JSONArray jsonMetadataValidationRules)
			throws HpcException {
		List<HpcMetadataValidationRule> validationRules = new ArrayList<>();

		// Iterate through the rules and map to POJO.
		Iterator<JSONObject> rulesIterator = jsonMetadataValidationRules.iterator();
		while (rulesIterator.hasNext()) {
			JSONObject jsonMetadataValidationRule = rulesIterator.next();

			if (!jsonMetadataValidationRule.containsKey("attribute")
					|| !jsonMetadataValidationRule.containsKey("mandatory")
					|| !jsonMetadataValidationRule.containsKey("ruleEnabled")) {
				throw new HpcException("Invalid rule JSON object: " + jsonMetadataValidationRule,
						HpcErrorType.DATABASE_ERROR);
			}

			// JSON -> POJO.
			HpcMetadataValidationRule metadataValidationRule = new HpcMetadataValidationRule();
			metadataValidationRule.setAttribute((String) jsonMetadataValidationRule.get("attribute"));
			metadataValidationRule.setMandatory((Boolean) jsonMetadataValidationRule.get("mandatory"));
			metadataValidationRule.setRuleEnabled((Boolean) jsonMetadataValidationRule.get("ruleEnabled"));
			metadataValidationRule.setDefaultValue((String) jsonMetadataValidationRule.get("defaultValue"));
			metadataValidationRule.setDefaultUnit((String) jsonMetadataValidationRule.get("defaultUnit"));
			metadataValidationRule.setDescription((String) jsonMetadataValidationRule.get("description"));
			metadataValidationRule.setDateFormat((String) jsonMetadataValidationRule.get("dateFormat"));
			metadataValidationRule
					.setControllerAttribute((String) jsonMetadataValidationRule.get("controllerAttribute"));
			metadataValidationRule.setControllerValue((String) jsonMetadataValidationRule.get("controllerValue"));
			if (jsonMetadataValidationRule.get("encrypted") != null)
				metadataValidationRule.setEncrypted((Boolean) jsonMetadataValidationRule.get("encrypted"));

			JSONArray jsonCollectionTypes = (JSONArray) jsonMetadataValidationRule.get("collectionTypes");
			if (jsonCollectionTypes != null) {
				Iterator<String> collectionTypeIterator = jsonCollectionTypes.iterator();
				while (collectionTypeIterator.hasNext()) {
					metadataValidationRule.getCollectionTypes().add(collectionTypeIterator.next());
				}
			}

			// Extract the valid values.
			JSONArray jsonValidValues = (JSONArray) jsonMetadataValidationRule.get("validValues");
			if (jsonValidValues != null) {
				Iterator<String> validValuesIterator = jsonValidValues.iterator();
				while (validValuesIterator.hasNext()) {
					metadataValidationRule.getValidValues().add(validValuesIterator.next());
				}
			}

			validationRules.add(metadataValidationRule);
		}

		return validationRules;
	}
}
