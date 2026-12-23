/**
 * HpcDataManagementConfigurationLocator.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.service.impl;

import static gov.nih.nci.hpc.util.HpcUtil.toNormalizedPath;

import java.util.AbstractMap;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import gov.nih.nci.hpc.dao.HpcDataManagementConfigurationDAO;
import gov.nih.nci.hpc.domain.datatransfer.HpcArchiveType;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration;
import gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration;
import gov.nih.nci.hpc.domain.model.HpcDistinguishedNameSearch;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.integration.HpcDataManagementProxy;

/**
 * HPC Data Management configuration locator.
 *
 * <p>A reload loads and validates the configurations into a new snapshot first ({@link #prepare()}),
 * and only then publishes it ({@link #publish(Configurations)}), so a failed reload leaves the
 * previously published configurations in use.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcDataManagementConfigurationLocator extends AbstractMap<String, HpcDataManagementConfiguration> {

	// Writers prepare on one lock; readers and publishers use a separate, short-held lock.
	static final Object RELOAD_LOCK = new Object();
	static final Object PUBLICATION_LOCK = new Object();

	/**
	 * One immutable, loaded and validated snapshot of every related data management configuration
	 * map.
	 */
	static final class Configurations {

		// The data management configurations by ID.
		private final Map<String, HpcDataManagementConfiguration> configurations;

		// The data management configurations by base path.
		private final Map<String, HpcDataManagementConfiguration> basePathConfigurations;

		// The DOCs.
		private final Set<String> docs;

		// The S3 archive configurations by ID.
		private final Map<String, HpcDataTransferConfiguration> s3ArchiveConfigurations;

		// The distinguished name searches by base path.
		private final Map<String, HpcDistinguishedNameSearch> distinguishedNameSearches;

		/**
		 * Create an immutable snapshot from the maps built during preparation.
		 *
		 * @param configurations The data management configurations by ID.
		 * @param basePathConfigurations The data management configurations by base path.
		 * @param docs The DOCs.
		 * @param s3ArchiveConfigurations The S3 archive configurations by ID.
		 * @param distinguishedNameSearches The distinguished name searches by base path.
		 */
		Configurations(Map<String, HpcDataManagementConfiguration> configurations,
				Map<String, HpcDataManagementConfiguration> basePathConfigurations, Set<String> docs,
				Map<String, HpcDataTransferConfiguration> s3ArchiveConfigurations,
				Map<String, HpcDistinguishedNameSearch> distinguishedNameSearches) {
			this.configurations = Collections.unmodifiableMap(new HashMap<>(configurations));
			this.basePathConfigurations = Collections.unmodifiableMap(new HashMap<>(basePathConfigurations));
			this.docs = Collections.unmodifiableSet(new HashSet<>(docs));
			this.s3ArchiveConfigurations = Collections.unmodifiableMap(new HashMap<>(s3ArchiveConfigurations));
			this.distinguishedNameSearches = Collections.unmodifiableMap(new HashMap<>(distinguishedNameSearches));
		}

		HpcDataManagementConfiguration get(Object configurationId) {
			return configurations.get(configurationId);
		}
	}

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The Data Management Proxy instance.
	@Autowired
	private HpcDataManagementProxy dataManagementProxy = null;

	// The Data Management Configuration DAO instance.
	@Autowired
	private HpcDataManagementConfigurationDAO dataManagementConfigurationDAO = null;

	// All related configurations, replaced with one immutable snapshot on reload.
	private volatile Configurations configurations = new Configurations(Map.of(), Map.of(), Set.of(), Map.of(),
			Map.of());

	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Default constructor for Spring Dependency Injection. */
	private HpcDataManagementConfigurationLocator() {
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	/**
	 * Get all supported base paths.
	 *
	 * @return A list of all supported base paths.
	 */
	public Set<String> getBasePaths() {
		Configurations snapshot = configurations;
		return snapshot.basePathConfigurations.keySet();
	}

	/**
	 * Get all supported DOCs.
	 *
	 * @return A list of all supported base paths.
	 */
	public Set<String> getDocs() {
		Configurations snapshot = configurations;
		return snapshot.docs;
	}

	/**
	 * Get the data management configuration by ID.
	 *
	 * @param configurationId The configuration ID.
	 * @return The configuration, or null if not found.
	 */
	@Override
	public HpcDataManagementConfiguration get(Object configurationId) {
		Configurations snapshot = configurations;
		return snapshot.configurations.get(configurationId);
	}

	/**
	 * Get the entries from one published snapshot.
	 *
	 * @return An immutable set of configuration entries.
	 */
	@Override
	public Set<Entry<String, HpcDataManagementConfiguration>> entrySet() {
		Configurations snapshot = configurations;
		return snapshot.configurations.entrySet();
	}

	/**
	 * Get configuration ID by base path.
	 *
	 * @param basePath The base path to get the config for.
	 * @return A configuration ID, or null if not found.
	 */
	public String getConfigurationId(String basePath) {
		Configurations snapshot = configurations;
		HpcDataManagementConfiguration configuration = snapshot.basePathConfigurations.get(basePath);
		return configuration != null ? configuration.getId() : null;
	}

	/**
	 * Get Data Transfer configuration to access a file in the archive (upload,
	 * download , delete, etc)
	 *
	 * @param configurationId          The data management configuration ID.
	 * @param s3ArchiveConfigurationId (Optional) S3 archive configuration ID.
	 * @param dataTransferType         The data transfer type.
	 * @return The data transfer configuration for the requested configuration ID
	 *         and data transfer type for uploading.
	 * @throws HpcException if the configuration was not found.
	 */
	public HpcDataTransferConfiguration getDataTransferConfiguration(String configurationId,
			String s3ArchiveConfigurationId, HpcDataTransferType dataTransferType) throws HpcException {
		Configurations snapshot = configurations;
		HpcDataManagementConfiguration dataManagementConfiguration = snapshot.configurations.get(configurationId);
		if (dataManagementConfiguration != null) {
			return dataTransferType.equals(HpcDataTransferType.S_3)
					? getS3ArchiveConfiguration(snapshot.s3ArchiveConfigurations,
							!StringUtils.isEmpty(s3ArchiveConfigurationId) ? s3ArchiveConfigurationId
									: dataManagementConfiguration.getS3DefaultDownloadConfigurationId())
					: dataManagementConfiguration.getGlobusConfiguration();
		}

		// Configuration was not found.
		throw new HpcException("Could not locate data transfer configuration: " + configurationId + ", "
				+ dataTransferType.value() + ", S3 Archive: " + s3ArchiveConfigurationId,
				HpcErrorType.UNEXPECTED_ERROR);
	}

	/**
	 * Get the Archive Data Transfer type.
	 *
	 * @param configurationId The data management configuration ID.
	 * @return The archive data transfer type for this configuration ID.
	 * @throws HpcException if the configuration was not found.
	 */
	public HpcDataTransferType getArchiveDataTransferType(String configurationId) throws HpcException {
		Configurations snapshot = configurations;
		HpcDataManagementConfiguration dataManagementConfiguration = snapshot.configurations.get(configurationId);
		if (dataManagementConfiguration != null) {
			return dataManagementConfiguration.getArchiveDataTransferType();
		}

		// Configuration was not found.
		throw new HpcException("Could not locate configuration: " + configurationId, HpcErrorType.UNEXPECTED_ERROR);
	}

	/**
	 * Reload the data management configurations from the DB: load and validate them into a new
	 * snapshot, then publish it. If loading or validation fails, the previously published
	 * configurations remain in use.
	 * 
	 * @return A collection with all the data management configurations.
	 * @throws HpcException On configuration error.
	 */
	public Collection<HpcDataManagementConfiguration> reload() throws HpcException {
		synchronized (RELOAD_LOCK) {
			final Configurations configurations = prepare();
			synchronized (PUBLICATION_LOCK) {
				publish(configurations);
			}
			logPublished(configurations);
			return configurations.configurations.values();
		}
	}

	/**
	 * Load the data management configurations from the DB and validate them into a new snapshot. The
	 * published configurations are not changed.
	 * 
	 * @return The loaded and validated configurations.
	 * @throws HpcException On configuration error.
	 */
	Configurations prepare() throws HpcException {
		final Map<String, HpcDataManagementConfiguration> configurations = new HashMap<>();
		final Map<String, HpcDataManagementConfiguration> basePathConfigurations = new HashMap<>();
		final Set<String> docs = new HashSet<>();
		final Map<String, HpcDataTransferConfiguration> s3ArchiveConfigurations = new HashMap<>();
		final Map<String, HpcDistinguishedNameSearch> distinguishedNameSearches = new HashMap<>();

		// Load the distinguished name search bases.
		dataManagementConfigurationDAO.getDistinguishedNameSearches()
				.forEach(distinguishedNameSearch -> distinguishedNameSearches
						.put(toNormalizedPath(distinguishedNameSearch.getBasePath()), distinguishedNameSearch));

		// Load the S3 archive configurations.
		dataManagementConfigurationDAO.getS3ArchiveConfigurations()
				.forEach(s3ArchiveConfiguration -> s3ArchiveConfigurations
						.put(s3ArchiveConfiguration.getId(), s3ArchiveConfiguration));

		// Load the data management configurations.
		for (HpcDataManagementConfiguration dataManagementConfiguration : dataManagementConfigurationDAO
				.getDataManagementConfigurations()) {
			// Ensure the base path is in the form of a relative path, and one level deep
			// (i.e.
			// /base-path).
			String basePath = dataManagementProxy.getRelativePath(dataManagementConfiguration.getBasePath());
			if (basePath.split("/").length != 2) {
				throw new HpcException("Invalid base path [" + basePath + "]. Only one level path supported.",
						HpcErrorType.UNEXPECTED_ERROR);
			}
			dataManagementConfiguration.setBasePath(basePath);

			// Ensure base path is unique (i.e. no 2 configurations share the same base
			// path).
			if (basePathConfigurations.put(basePath, dataManagementConfiguration) != null) {
				throw new HpcException("Duplicate base-path in data management configurations:"
						+ dataManagementConfiguration.getBasePath(), HpcErrorType.UNEXPECTED_ERROR);
			}

			// Determine the archive data transfer type.
			// Note: Currently the transfer into the archive can be supported by either S3
			// or Globus. We use Globus data-transfer proxy to transfer into POSIX archive.
			HpcArchiveType globusArchiveType = dataManagementConfiguration.getGlobusConfiguration()
					.getBaseArchiveDestination().getType();
			boolean s3Archive = !StringUtils.isEmpty(dataManagementConfiguration.getS3UploadConfigurationId());
			if (s3Archive
					&& (globusArchiveType == null || globusArchiveType.equals(HpcArchiveType.TEMPORARY_ARCHIVE))) {
				dataManagementConfiguration.setArchiveDataTransferType(HpcDataTransferType.S_3);
			} else if ((globusArchiveType != null && globusArchiveType.equals(HpcArchiveType.ARCHIVE)) && !s3Archive) {
				dataManagementConfiguration.setArchiveDataTransferType(HpcDataTransferType.GLOBUS);
			} else {
				throw new HpcException(
						"Invalid S3/Globus archive type configuration: " + dataManagementConfiguration.getBasePath(),
						HpcErrorType.UNEXPECTED_ERROR);
			}

			// Validate S3 Archive configurations.
			if (s3Archive) {
				// If the upload S3 configuration or default S3 download configuration not
				// found, an
				// exception will be thrown.
				getS3ArchiveConfiguration(s3ArchiveConfigurations,
						dataManagementConfiguration.getS3UploadConfigurationId());
				getS3ArchiveConfiguration(s3ArchiveConfigurations,
						dataManagementConfiguration.getS3DefaultDownloadConfigurationId());
			}

			// Populate the DOCs list.
			docs.add(dataManagementConfiguration.getDoc());

			// Populate the configurationId -> configuration map.
			configurations.put(dataManagementConfiguration.getId(), dataManagementConfiguration);
		}

		return new Configurations(configurations, basePathConfigurations, docs, s3ArchiveConfigurations,
				distinguishedNameSearches);
	}

	/**
	 * Capture the currently published configuration snapshot. Callers that need a consistent
	 * snapshot with system accounts must call this while holding {@link #PUBLICATION_LOCK}.
	 *
	 * @return The currently published configurations.
	 */
	Configurations snapshot() {
		return configurations;
	}

	/**
	 * Publish a snapshot loaded by {@link #prepare()}. The caller must hold {@link #PUBLICATION_LOCK};
	 * one volatile write replaces all related maps together.
	 *
	 * @param configurations The loaded and validated configurations.
	 */
	void publish(Configurations configurations) {
		this.configurations = configurations;
	}

	/** Log a published snapshot after releasing the publication lock. */
	void logPublished(Configurations configurations) {
		logger.trace("Data Management Configurations: {}", configurations.configurations);
	}

	/**
	 * Get S3 Archive configuration by ID.
	 *
	 * @param s3ArchiveConfigurationId The S3 archive configuration ID.
	 * @return The S3 configuration for the requested S3 configuration ID.
	 * @throws HpcException if the configuration was not found.
	 */
	public HpcDataTransferConfiguration getS3ArchiveConfiguration(String s3ArchiveConfigurationId) throws HpcException {
		Configurations snapshot = configurations;
		return getS3ArchiveConfiguration(snapshot.s3ArchiveConfigurations, s3ArchiveConfigurationId);
	}

	/**
	 * Get Distinguished Name Search.
	 *
	 * @param basePath The base path of the mounted disk on DME server to get the
	 *                 search base for.
	 * @return The distinguished name search base, or null if not found.
	 */
	public HpcDistinguishedNameSearch getDistinguishedNameSearch(String basePath) {
		Configurations snapshot = configurations;
		return snapshot.distinguishedNameSearches.get(basePath);
	}

	/**
	 * Get all supported DN search base paths.
	 *
	 * @return A list of all supported DN search base paths.
	 */
	public Set<String> getDistinguishedNameSearchBasePaths() {
		Configurations snapshot = configurations;
		return snapshot.distinguishedNameSearches.keySet();
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Get an S3 Archive configuration by ID from a map, and validate its encryption settings.
	 *
	 * @param s3ArchiveConfigurations  The S3 archive configurations by ID.
	 * @param s3ArchiveConfigurationId The S3 archive configuration ID.
	 * @return The S3 configuration for the requested S3 configuration ID.
	 * @throws HpcException if the configuration was not found or is misconfigured.
	 */
	private static HpcDataTransferConfiguration getS3ArchiveConfiguration(
			Map<String, HpcDataTransferConfiguration> s3ArchiveConfigurations, String s3ArchiveConfigurationId)
			throws HpcException {
		HpcDataTransferConfiguration s3ArchiveConfiguration = s3ArchiveConfigurations.get(s3ArchiveConfigurationId);

		if (s3ArchiveConfiguration == null) {
			throw new HpcException("Could not locate S3 archive configuration: " + s3ArchiveConfigurationId,
					HpcErrorType.INVALID_REQUEST_INPUT);
		}

		// Ensure encryption algorithm and key are both defined or both omitted.
		if ((StringUtils.isEmpty(s3ArchiveConfiguration.getEncryptionAlgorithm())
				&& !StringUtils.isEmpty(s3ArchiveConfiguration.getEncryptionKey()))
				|| (!StringUtils.isEmpty(s3ArchiveConfiguration.getEncryptionAlgorithm())
						&& StringUtils.isEmpty(s3ArchiveConfiguration.getEncryptionKey()))) {
			throw new HpcException(
					"Misconfigured encryption key/algorithm for S3 archive configuration: " + s3ArchiveConfigurationId,
					HpcErrorType.UNEXPECTED_ERROR);
		}

		return s3ArchiveConfiguration;
	}
}
