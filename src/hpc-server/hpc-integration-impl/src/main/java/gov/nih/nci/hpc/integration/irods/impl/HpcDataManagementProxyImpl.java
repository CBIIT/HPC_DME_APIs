/**
 * HpcDataManagementProxyImpl.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.integration.irods.impl;

import static gov.nih.nci.hpc.util.HpcUtil.decodeGroupName;
import static gov.nih.nci.hpc.util.HpcUtil.encodeGroupName;

import java.io.IOException;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.irods.jargon.core.exception.DataNotFoundException;
import org.irods.jargon.core.exception.DuplicateDataException;
import org.irods.jargon.core.exception.FileNotFoundException;
import org.irods.jargon.core.exception.InvalidGroupException;
import org.irods.jargon.core.exception.InvalidInputParameterException;
import org.irods.jargon.core.exception.InvalidUserException;
import org.irods.jargon.core.exception.JargonException;
import org.irods.jargon.core.protovalues.FilePermissionEnum;
import org.irods.jargon.core.protovalues.UserTypeEnum;
import org.irods.jargon.core.pub.BulkAVUOperationResponse;
import org.irods.jargon.core.pub.BulkAVUOperationResponse.ResultStatus;
import org.irods.jargon.core.pub.CollectionAO;
import org.irods.jargon.core.pub.CollectionAndDataObjectListAndSearchAO;
import org.irods.jargon.core.pub.DataObjectAO;
import org.irods.jargon.core.pub.domain.AvuData;
import org.irods.jargon.core.pub.domain.Collection;
import org.irods.jargon.core.pub.domain.DataObject;
import org.irods.jargon.core.pub.domain.User;
import org.irods.jargon.core.pub.domain.UserFilePermission;
import org.irods.jargon.core.pub.domain.UserGroup;
import org.irods.jargon.core.pub.io.IRODSFile;
import org.irods.jargon.core.pub.io.IRODSFileFactory;
import org.irods.jargon.core.query.AVUQueryElement;
import org.irods.jargon.core.query.AVUQueryElement.AVUQueryPart;
import org.irods.jargon.core.query.CollectionAndDataObjectListingEntry;
import org.irods.jargon.core.query.JargonQueryException;
import org.irods.jargon.core.query.MetaDataAndDomainData;
import org.irods.jargon.core.query.QueryConditionOperators;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.CollectionUtils;

import gov.nih.nci.hpc.domain.datamanagement.HpcCollection;
import gov.nih.nci.hpc.domain.datamanagement.HpcCollectionListingEntry;
import gov.nih.nci.hpc.domain.datamanagement.HpcDataObject;
import gov.nih.nci.hpc.domain.datamanagement.HpcPathAttributes;
import gov.nih.nci.hpc.domain.datamanagement.HpcPermission;
import gov.nih.nci.hpc.domain.datamanagement.HpcPermissionForCollection;
import gov.nih.nci.hpc.domain.datamanagement.HpcSubjectPermission;
import gov.nih.nci.hpc.domain.datamanagement.HpcSubjectType;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.error.HpcRequestRejectReason;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataEntry;
import gov.nih.nci.hpc.domain.metadata.HpcMetadataQuery;
import gov.nih.nci.hpc.domain.user.HpcAuthenticationType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccount;
import gov.nih.nci.hpc.domain.user.HpcNciAccount;
import gov.nih.nci.hpc.domain.user.HpcUserRole;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.integration.HpcDataManagementProxy;

/**
 * HPC Data Management Proxy iRODS Implementation.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcDataManagementProxyImpl implements HpcDataManagementProxy {
	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The iRODS connection.
	@Autowired
	private HpcIRODSConnection irodsConnection = null;

	// Default metadata unit value
	private static String DEFAULT_METADATA_UNIT = "EMPTY_ATTR_UNIT";

	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Default Constructor. */
	private HpcDataManagementProxyImpl() {
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	// ---------------------------------------------------------------------//
	// HpcDataManagementProxyImpl Interface Implementation
	// ---------------------------------------------------------------------//

	@Override
	public Object authenticate(HpcIntegratedSystemAccount dataManagementAccount,
			HpcAuthenticationType authenticationType) throws HpcException {
		return irodsConnection.authenticate(dataManagementAccount, authenticationType);
	}

	@Override
	public void disconnect(Object authenticatedToken) {
		irodsConnection.disconnect(authenticatedToken);
	}

	@Override
	public void createCollectionDirectory(Object authenticatedToken, String path) throws HpcException {
		IRODSFile collectionFile = null;
		try {
			collectionFile = irodsConnection.getIRODSFileFactory(authenticatedToken)
					.instanceIRODSFile(getAbsolutePath(path));
			mkdirs(collectionFile);

		} catch (JargonException e) {
			throw new HpcException("Failed to create a collection directory at path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);

		} finally {
			closeIRODSFile(collectionFile);
		}
	}

	@Override
	public void setCollectionPermissionInheritace(Object authenticatedToken, String path, boolean permissionInheritace)
			throws HpcException {
		try {
			irodsConnection.getCollectionAO(authenticatedToken).setAccessPermissionInherit(irodsConnection.getZone(),
					getAbsolutePath(path), permissionInheritace);

		} catch (JargonException e) {
			throw new HpcException(
					"Failed to set permission inheritance on a collection at path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public void createDataObjectFile(Object authenticatedToken, String path) throws HpcException {
		IRODSFile dataObjectFile = null;
		try {
			dataObjectFile = irodsConnection.getIRODSFileFactory(authenticatedToken)
					.instanceIRODSFile(getAbsolutePath(path));
			dataObjectFile.createNewFile();

		} catch (JargonException | IOException e) {
			logger.error("Failed to register file " + path, e);
			String[] exceptionMsg = e.getMessage().split("message:", 2);
			String errorMsg = exceptionMsg.length > 1 ? exceptionMsg[1] : exceptionMsg[0];
			throw new HpcException("Failed to register file " + path + ": " + errorMsg,
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);

		} finally {
			closeIRODSFile(dataObjectFile);
		}
	}

	@Override
	public boolean delete(Object authenticatedToken, String path) throws HpcException {
		try {
			IRODSFile irodsPath = irodsConnection.getIRODSFileFactory(authenticatedToken)
					.instanceIRODSFile(getAbsolutePath(path));
			return irodsPath.deleteWithForceOption();

		} catch (JargonException e) {
			throw new HpcException("Failed to delete " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public boolean move(Object authenticatedToken, String sourcePath, String destinationPath) throws HpcException {
		IRODSFile irodsSourcePath = null;
		IRODSFile irodsDestinationPath = null;

		try {
			IRODSFileFactory irodsFileFactory = irodsConnection.getIRODSFileFactory(authenticatedToken);
			irodsSourcePath = irodsFileFactory.instanceIRODSFile(getAbsolutePath(sourcePath));
			irodsDestinationPath = irodsFileFactory.instanceIRODSFile(getAbsolutePath(destinationPath));

			return irodsSourcePath.renameTo(irodsDestinationPath);

		} catch (Exception e) {
			logger.error("Failed to move/rename " + sourcePath, e);

			String[] exceptionMsg = e.getMessage().split("Exception:", 2);
			String errorMsg = exceptionMsg.length > 1 ? exceptionMsg[1] : exceptionMsg[0];
			throw new HpcException("Failed to move/rename " + sourcePath + ": " + errorMsg,
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		} finally {
			closeIRODSFile(irodsSourcePath);
			closeIRODSFile(irodsDestinationPath);
		}
	}

	@Override
	public void addMetadataToCollection(Object authenticatedToken, String path, List<HpcMetadataEntry> metadataEntries)
			throws HpcException {
		List<AvuData> avuDatas = new ArrayList<AvuData>();

		try {
			for (HpcMetadataEntry metadataEntry : metadataEntries) {

				if (StringUtils.isEmpty(metadataEntry.getValue())) {
					continue;
				}
				avuDatas.add(AvuData.instance(metadataEntry.getAttribute(), metadataEntry.getValue(),
						!StringUtils.isEmpty(metadataEntry.getUnit()) ? metadataEntry.getUnit()
								: DEFAULT_METADATA_UNIT));
			}

			if (!avuDatas.isEmpty()) {
				// Add bulk metadata to iRODS, and validate the result.
				for (BulkAVUOperationResponse addAvuResponse : irodsConnection.getCollectionAO(authenticatedToken)
						.addBulkAVUMetadataToCollection(getAbsolutePath(path), avuDatas)) {
					if (addAvuResponse.getResultStatus() != ResultStatus.OK) {
						// Add metadata failed.
						String message = "Failed to add metadata to a collection [" + path + "]: "
								+ addAvuResponse.getResultStatus() + " - " + addAvuResponse.getMessage();
						throw new HpcException(message, HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS);
					}
				}
			}

		} catch (JargonException e) {
			throw new HpcException("Failed to add metadata to a collection at path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public void updateCollectionMetadata(Object authenticatedToken, String path, List<HpcMetadataEntry> metadataEntries)
			throws HpcException {
		try {
			String absolutePath = getAbsolutePath(path);
			CollectionAO collectionAO = irodsConnection.getCollectionAO(authenticatedToken);
			List<MetaDataAndDomainData> metadataAvus = collectionAO.findMetadataValuesForCollection(absolutePath);

			for (HpcMetadataEntry metadataEntry : metadataEntries) {

				if (StringUtils.isEmpty(metadataEntry.getValue())) {

					// Attribute does not have value, so delete it
					for (MetaDataAndDomainData metadata : metadataAvus) {
						if (metadataEntry.getAttribute().contentEquals(metadata.getAvuAttribute())) {
							collectionAO.deleteAVUMetadata(absolutePath, AvuData.instance(metadata.getAvuAttribute(),
									metadata.getAvuValue(), metadata.getAvuUnit()));
							break;
						}
					}
				} else {

					AvuData avuData = AvuData.instance(metadataEntry.getAttribute(), metadataEntry.getValue(),
							!StringUtils.isEmpty(metadataEntry.getUnit()) ? metadataEntry.getUnit()
									: DEFAULT_METADATA_UNIT);
					try {
						collectionAO.modifyAvuValueBasedOnGivenAttributeAndUnit(absolutePath, avuData);

					} catch (DataNotFoundException e) {
						// Metadata was not found to update. Add it.
						collectionAO.addAVUMetadata(absolutePath, avuData);
					}
				}
			}

		} catch (JargonException e) {
			throw new HpcException("Failed to update collection metadata for path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		} catch (JargonQueryException e1) {
			throw new HpcException("Failed to obtain collection metadata for path: " + path + ": " + e1.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e1);
		}
	}

	// TODO - remove synchronized after testing if this resolved the duplicated
	// metadata
	@Override
	public synchronized void addMetadataToDataObject(Object authenticatedToken, String path,
			List<HpcMetadataEntry> metadataEntries) throws HpcException {
		List<AvuData> avuDatas = new ArrayList<AvuData>();

		try {
			for (HpcMetadataEntry metadataEntry : metadataEntries) {
				avuDatas.add(AvuData.instance(metadataEntry.getAttribute(), metadataEntry.getValue(),
						!StringUtils.isEmpty(metadataEntry.getUnit()) ? metadataEntry.getUnit()
								: DEFAULT_METADATA_UNIT));
			}

			if (!avuDatas.isEmpty()) {
				// Add bulk metadata to iRODS, and validate the result.
				for (BulkAVUOperationResponse addAvuResponse : irodsConnection.getDataObjectAO(authenticatedToken)
						.addBulkAVUMetadataToDataObject(getAbsolutePath(path), avuDatas)) {
					if (!addAvuResponse.getResultStatus().equals(ResultStatus.OK)) {
						// Add metadata failed.
						String message = "Failed to add metadata to a data object [" + path + "]: "
								+ addAvuResponse.getResultStatus() + " - " + addAvuResponse.getMessage();
						throw new HpcException(message, HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS);
					}
				}
			}

		} catch (DuplicateDataException dde) {
			throw new HpcException("Failed to add metadata to a data object: " + dde.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, dde);
		} catch (JargonException e) {
			throw new HpcException("Failed to add metadata to a data object: " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public void updateDataObjectMetadata(Object authenticatedToken, String path, List<HpcMetadataEntry> metadataEntries)
			throws HpcException {

		try {
			String absolutePath = getAbsolutePath(path);
			DataObjectAO dataObjectAO = irodsConnection.getDataObjectAO(authenticatedToken);
			List<MetaDataAndDomainData> metadataAvus = dataObjectAO.findMetadataValuesForDataObject(absolutePath);
			for (HpcMetadataEntry metadataEntry : metadataEntries) {

				if (StringUtils.isEmpty(metadataEntry.getValue())) {

					// Attribute does not have value, so delete it
					for (MetaDataAndDomainData metadata : metadataAvus) {
						if (metadataEntry.getAttribute().contentEquals(metadata.getAvuAttribute())) {
							dataObjectAO.deleteAVUMetadata(absolutePath, AvuData.instance(metadata.getAvuAttribute(),
									metadata.getAvuValue(), metadata.getAvuUnit()));
							break;
						}
					}
				} else {
					AvuData avuData = AvuData.instance(metadataEntry.getAttribute(), metadataEntry.getValue(),
							!StringUtils.isEmpty(metadataEntry.getUnit()) ? metadataEntry.getUnit()
									: DEFAULT_METADATA_UNIT);
					try {
						dataObjectAO.modifyAvuValueBasedOnGivenAttributeAndUnit(absolutePath, avuData);

					} catch (DataNotFoundException e) {
						// Metadata was not found to update. Add it.
						dataObjectAO.addAVUMetadata(absolutePath, avuData);
					}
				}
			}

		} catch (JargonException e) {
			throw new HpcException("Failed to update data object metadata: " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public boolean isPathParentDirectory(Object authenticatedToken, String path) throws HpcException {
		IRODSFile parentPath = getParentPath(authenticatedToken, path);
		return (parentPath != null && parentPath.isDirectory());
	}

	@Override
	public HpcPathAttributes getPathAttributes(Object authenticatedToken, String path) throws HpcException {
		IRODSFile file = null;
		HpcPathAttributes attributes = new HpcPathAttributes();
		try {
			file = irodsConnection.getIRODSFileFactory(authenticatedToken).instanceIRODSFile(getAbsolutePath(path));
			attributes.setExists(file.exists());
			attributes.setIsDirectory(file.isDirectory());
			attributes.setIsFile(file.isFile());
			attributes.setSize(-1);
			attributes.setIsAccessible(file.canWrite());
			if (attributes.getIsDirectory()) {
				attributes.getFiles().addAll(Arrays.asList(file.list()));
			}

		} catch (JargonException e) {
			throw new HpcException("Failed to check if a path exists: " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);

		} finally {
			closeIRODSFile(file);
		}

		return attributes;
	}

	@Override
	public HpcCollection getCollection(Object authenticatedToken, String path, boolean list, String linkSourcePath)
			throws HpcException {
		String collectionListingPath = StringUtils.isEmpty(linkSourcePath) ? path : linkSourcePath;
		try {
			return toHpcCollection(
					irodsConnection.getCollectionAO(authenticatedToken).findByAbsolutePath(getAbsolutePath(path)), list
							? irodsConnection.getCollectionAndDataObjectListAndSearchAO(authenticatedToken)
									.listDataObjectsAndCollectionsUnderPath(getAbsolutePath(collectionListingPath))
							: null);

		} catch (Exception e) {
			throw new HpcException("Failed to get Collection at path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public HpcCollection getCollectionChildren(Object authenticatedToken, String path, String linkSourcePath)
			throws HpcException {
		String collectionListingPath = StringUtils.isEmpty(linkSourcePath) ? path : linkSourcePath;
		try {

			return toHpcCollectionChildren(irodsConnection.getCollectionAndDataObjectListAndSearchAO(authenticatedToken)
					.listDataObjectsAndCollectionsUnderPath(getAbsolutePath(collectionListingPath)));

		} catch (Exception e) {
			throw new HpcException("Failed to get Collection at path " + collectionListingPath + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public HpcCollection getCollectionChildrenWithPaging(Object authenticatedToken, String path, Integer offset,
			String linkSourcePath) throws HpcException {
		String collectionListingPath = StringUtils.isEmpty(linkSourcePath) ? path : linkSourcePath;
		try {
			// In case there are no more records from this offset, fetch from offset 0 to
			// get total records.
			List<CollectionAndDataObjectListingEntry> firstEntries;
			// Get the child collection from the offset specified.
			List<CollectionAndDataObjectListingEntry> collectionEntries = irodsConnection
					.getCollectionAndDataObjectListAndSearchAO(authenticatedToken)
					.listCollectionsUnderPath(getAbsolutePath(collectionListingPath), offset);
			int collectionTotalRecords = !collectionEntries.isEmpty() ? collectionEntries.get(0).getTotalRecords() : 0;

			// If requested from an offset and there are no more collection entries, obtain
			// the total count by fetching from offset 0.
			if (offset > 0 && collectionEntries.isEmpty()) {
				firstEntries = irodsConnection.getCollectionAndDataObjectListAndSearchAO(authenticatedToken)
						.listCollectionsUnderPath(getAbsolutePath(collectionListingPath), 0);
				collectionTotalRecords = !firstEntries.isEmpty() ? firstEntries.get(0).getTotalRecords() : 0;
			}
			int dataObjectOffset = offset - collectionTotalRecords > 0 ? offset - collectionTotalRecords : 0;

			// Get the child dataobject from the offset specified.
			List<CollectionAndDataObjectListingEntry> dataObjectEntries = irodsConnection
					.getCollectionAndDataObjectListAndSearchAO(authenticatedToken)
					.listDataObjectsUnderPath(getAbsolutePath(collectionListingPath), dataObjectOffset);
			int dataObjectTotalRecords = !dataObjectEntries.isEmpty() ? dataObjectEntries.get(0).getTotalRecords() : 0;

			// If requested from an offset and there are no more data object entries, obtain
			// the total count by fetching from offset 0.
			if (dataObjectOffset > 0 && dataObjectEntries.isEmpty()) {
				firstEntries = irodsConnection.getCollectionAndDataObjectListAndSearchAO(authenticatedToken)
						.listDataObjectsUnderPath(getAbsolutePath(collectionListingPath), 0);
				dataObjectTotalRecords = !firstEntries.isEmpty() ? firstEntries.get(0).getTotalRecords() : 0;
			}

			// Set the entries fetched into HpcCollection
			if (collectionTotalRecords > offset + collectionEntries.size()) {
				HpcCollection collection = toHpcCollectionChildren(collectionEntries);
				// There are more collection entries, so no need to add the dataObjects
				collection.setSubCollectionsTotalRecords(collectionTotalRecords);
				collection.setDataObjectsTotalRecords(dataObjectTotalRecords);
			} else {
				// Either there are no collections or no more collection entries so add
				// dataObjectEntries up to our max.
				if (!dataObjectEntries.isEmpty()) {
					int index = 0;
					for (int i = collectionEntries.size(); i < irodsConnection.maxFilesAndDirsQueryMax; i++) {
						if (index < dataObjectEntries.size())
							collectionEntries.add(dataObjectEntries.get(index++));
					}
				}
			}
			HpcCollection collection = toHpcCollectionChildren(collectionEntries);
			collection.setSubCollectionsTotalRecords(collectionTotalRecords);
			collection.setDataObjectsTotalRecords(dataObjectTotalRecords);

			return collection;

		} catch (Exception e) {
			throw new HpcException("Failed to get Collection at path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public List<HpcMetadataEntry> getCollectionMetadata(Object authenticatedToken, String path) throws HpcException {
		try {
			return toHpcMetadata(irodsConnection.getCollectionAO(authenticatedToken)
					.findMetadataValuesForCollection(getAbsolutePath(path)));

		} catch (Exception e) {
			throw new HpcException("Failed to get metadata of a collection at path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public HpcDataObject getDataObject(Object authenticatedToken, String path) throws HpcException {
		try {
			return toHpcDataObject(
					irodsConnection.getDataObjectAO(authenticatedToken).findByAbsolutePath(getAbsolutePath(path)));

		} catch (DataNotFoundException dnf) {
			return null;

		} catch (Exception e) {
			throw new HpcException("Failed to get Data Object: " + e.getMessage(), HpcErrorType.DATA_MANAGEMENT_ERROR,
					null, e);
		}
	}

	@Override
	public List<HpcDataObject> getDataObjects(Object authenticatedToken, List<HpcMetadataQuery> metadataQueries)
			throws HpcException {
		try {
			// Execute the query w/ Case insensitive query.
			List<DataObject> irodsDataObjects = irodsConnection.getDataObjectAO(authenticatedToken)
					.findDomainByMetadataQuery(toIRODSQuery(metadataQueries), 0, true);

			// Map the query results to a Domain POJO.
			List<HpcDataObject> hpcDataObjects = new ArrayList<HpcDataObject>();
			if (irodsDataObjects != null) {
				for (DataObject irodsDataObject : irodsDataObjects) {
					hpcDataObjects.add(toHpcDataObject(irodsDataObject));
				}
			}

			return hpcDataObjects;

		} catch (HpcException ex) {
			throw ex;

		} catch (Exception e) {
			throw new HpcException("Failed to get data objects: " + e.getMessage(), HpcErrorType.DATA_MANAGEMENT_ERROR,
					null, e);
		}
	}

	@Override
	public List<HpcMetadataEntry> getDataObjectMetadata(Object authenticatedToken, String path) throws HpcException {
		try {
			return toHpcMetadata(irodsConnection.getDataObjectAO(authenticatedToken)
					.findMetadataValuesForDataObject(getAbsolutePath(path)));

		} catch (FileNotFoundException e) {
			throw new HpcException("Data object doesn't exist: " + path, HpcErrorType.INVALID_REQUEST_INPUT);

		} catch (Exception e) {
			throw new HpcException("Failed to get metadata of a data object at path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public void addUser(Object authenticatedToken, HpcNciAccount nciAccount, HpcUserRole userRole) throws HpcException {
		// Instantiate an iRODS user domain object.
		User irodsUser = new User();
		irodsUser.setName(nciAccount.getUserId());
		irodsUser.setInfo(nciAccount.getFirstName() + " " + nciAccount.getLastName());
		irodsUser.setComment("Created by HPC-DM API");
		irodsUser.setZone(irodsConnection.getZone());
		irodsUser.setUserType(toIRODSUserType(userRole));

		// Add the user to iRODS.
		try {
			irodsConnection.getUserAO(authenticatedToken).addUser(irodsUser);
			if (!irodsConnection.getPamAuthentication())
				updateNewUserAccount(authenticatedToken, irodsUser.getName());

		} catch (DuplicateDataException ex) {
			throw new HpcException("iRODS account already exists: " + nciAccount.getUserId(),
					HpcRequestRejectReason.USER_ALREADY_EXISTS, ex);

		} catch (Exception e) {
			throw new HpcException("Failed add iRODS user " + nciAccount.getUserId() + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public void deleteUser(Object authenticatedToken, String nciUserId) throws HpcException {
		// Delete the user in iRODS.
		try {
			irodsConnection.getUserAO(authenticatedToken).deleteUser(nciUserId);

		} catch (Exception e) {
			throw new HpcException("Failed delete iRODS user " + nciUserId + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public void updateUser(Object authenticatedToken, String username, String firstName, String lastName,
			HpcUserRole userRole) throws HpcException {
		// Get the iRODS user
		User irodsUser = getUser(authenticatedToken, username);
		if (irodsUser == null) {
			throw new HpcException("iRODS account does not exist: " + username,
					HpcRequestRejectReason.INVALID_DATA_MANAGEMENT_ACCOUNT);
		}

		// Update the iRODS user.
		irodsUser.setInfo(firstName + " " + lastName);
		irodsUser.setComment("Updated by HPC-DM API");
		irodsUser.setUserType(toIRODSUserType(userRole));

		try {
			irodsConnection.getUserAO(authenticatedToken).updateUser(irodsUser);

		} catch (Exception e) {
			throw new HpcException("Failed to update iRODS user " + username + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public HpcUserRole getUserRole(Object authenticatedToken, String username) throws HpcException {
		User irodsUser = getUser(authenticatedToken, username);
		if (irodsUser == null) {
			return null;
		}

		return toHpcUserRole(irodsUser.getUserType());
	}

	@Override
	public boolean userExists(Object authenticatedToken, String username) throws HpcException {
		return getUser(authenticatedToken, username) != null;
	}

	@Override
	public List<HpcSubjectPermission> getCollectionPermissions(Object authenticatedToken, String path)
			throws HpcException {
		try {
			return toHpcSubjectPermissions(authenticatedToken, irodsConnection.getCollectionAO(authenticatedToken)
					.listPermissionsForCollection(getAbsolutePath(path)));

		} catch (Exception e) {
			throw new HpcException("Failed to get collection permissions for path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public HpcSubjectPermission getCollectionPermission(Object authenticatedToken, String path, String userId)
			throws HpcException {
		try {
			return toHpcSubjectPermission(authenticatedToken, irodsConnection.getCollectionAO(authenticatedToken)
					.getPermissionForUserName(getAbsolutePath(path), userId), false);

		} catch (Exception e) {
			throw new HpcException("Failed to get collection permission for user " + userId + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public HpcSubjectPermission acquireCollectionPermission(Object authenticatedToken, String path, String userId)
			throws HpcException {
		try {
			HpcSubjectPermission hsPerm = null;
			UserFilePermission ufPerm = irodsConnection.getCollectionAO(authenticatedToken)
					.getPermissionForUserName(getAbsolutePath(path), userId);
			if (null == ufPerm) {
				hsPerm = new HpcSubjectPermission();
				hsPerm.setSubject(userId);
				hsPerm.setSubjectType(HpcSubjectType.USER);
				hsPerm.setPermission(HpcPermission.NONE);
			} else {
				hsPerm = toHpcSubjectPermission(authenticatedToken, ufPerm, false);
			}

			return hsPerm;

		} catch (Exception e) {
			String msg = String.format("Failed to acquire collection permission for user [%s]: %s", userId,
					e.getMessage());
			throw new HpcException(msg, HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public List<HpcPermissionForCollection> acquireChildrenCollectionsPermissionForUser(Object authenticatedToken,
			String parentPath, String userId) throws HpcException {

		List<HpcPermissionForCollection> hpcPermissionsForCollections = new ArrayList<>();
		logger.info("parentPath for geting child permissions: {}, userId: {}, irodsBasePath: {}", parentPath, userId,
				irodsConnection.getBasePath());
		try {
			String parent = !StringUtils.isEmpty(parentPath) ? parentPath : irodsConnection.getBasePath();
			CollectionAndDataObjectListAndSearchAO collectionListAO = irodsConnection
					.getCollectionAndDataObjectListAndSearchAO(authenticatedToken);
			// Each call returns one page of ACL rows (one row per collection and ACL entry),
			// so read pages until Jargon flags the last result; otherwise children past the
			// first page are silently omitted.
			int offset = 0;
			boolean lastPage = false;
			while (!lastPage) {
				List<CollectionAndDataObjectListingEntry> collectionsPermissions = collectionListAO
						.listCollectionsUnderPathWithPermissions(parent, offset, true);
				if (CollectionUtils.isEmpty(collectionsPermissions)) {
					// After a non-final page, an empty page means Jargon dropped a collection whose
					// ACL rows fill a whole page, so the rest cannot be read. Return what was
					// collected rather than nothing, since this list only drives display.
					if (offset > 0) {
						logger.warn("Collection permissions listing of {} stopped at offset {}; result may be incomplete",
								parent, offset);
					}
					break;
				}
				logger.debug("Children of path {} at offset {}: {}", parent, offset, collectionsPermissions.size());
				// Parse through the entry for each collection in the result
				for (CollectionAndDataObjectListingEntry collectionPermissions : collectionsPermissions) {
					// Parse through all the permissions associated with this collection
					List<UserFilePermission> userFilePermissions = collectionPermissions.getUserFilePermission();
					for (UserFilePermission userFilePermission : userFilePermissions) {
						// Obtain the permission for this specific user only if it exists
						if (userFilePermission.getUserName().equals(userId)) {
							HpcPermissionForCollection userCollectionPermission = new HpcPermissionForCollection();
							userCollectionPermission
									.setCollectionPath(getRelativePath(collectionPermissions.getPathOrName()));
							userCollectionPermission
									.setPermission(toHpcPermission(userFilePermission.getFilePermissionEnum()));
							hpcPermissionsForCollections.add(userCollectionPermission);
							break;
						}
					}
				}

				CollectionAndDataObjectListingEntry lastEntry = collectionsPermissions
						.get(collectionsPermissions.size() - 1);
				lastPage = lastEntry.isLastResult();
				if (!lastPage) {
					// Jargon drops a collection whose ACL rows cross the page boundary, and the
					// last returned entry's count is the row where the next page must start.
					// If the listing does not advance, stop and return what was collected
					// rather than loop forever or show nothing.
					if (lastEntry.getCount() <= offset) {
						logger.warn("Collection permissions listing of {} did not advance past offset {}; "
								+ "result may be incomplete", parent, offset);
						break;
					}
					offset = lastEntry.getCount();
				}
			}
			return hpcPermissionsForCollections;

		} catch (Exception e) {
			String msg = String.format("Failed to acquire collection permission for user [%s]: %s", userId,
					e.getMessage());
			throw new HpcException(msg, HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public void setCollectionPermission(Object authenticatedToken, String path, HpcSubjectPermission permissionRequest)
			throws HpcException {
		// Validate the permission string and convert to IRODS enum.
		FilePermissionEnum permission = toIRODSFilePermissionEnum(permissionRequest.getPermission());

		// Set the permission.
		try {
			irodsConnection.getCollectionAO(authenticatedToken).setAccessPermission(irodsConnection.getZone(),
					getAbsolutePath(path), encodeSubjectPermission(permissionRequest).getSubject(), true, permission);

		} catch (InvalidGroupException ige) {
			throw new HpcException(
					"Failed to set collection permission. Invalid group: " + permissionRequest.getSubject(),
					HpcErrorType.INVALID_REQUEST_INPUT, ige);

		} catch (InvalidUserException iue) {
			throw new HpcException(
					"Failed to set collection permission. "
							+ (permissionRequest.getSubjectType().equals(HpcSubjectType.USER) ? "Invalid user: "
									: "Invalid group: ")
							+ permissionRequest.getSubject(),
					HpcErrorType.INVALID_REQUEST_INPUT, iue);

		} catch (Exception e) {
			throw new HpcException("Failed to set collection permission for path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public List<HpcSubjectPermission> getDataObjectPermissions(Object authenticatedToken, String path)
			throws HpcException {
		try {
			return toHpcSubjectPermissions(authenticatedToken, irodsConnection.getDataObjectAO(authenticatedToken)
					.listPermissionsForDataObject(getAbsolutePath(path)));

		} catch (FileNotFoundException e) {
			throw new HpcException("Data object doesn't exist: " + path, HpcErrorType.INVALID_REQUEST_INPUT);

		} catch (Exception e) {
			throw new HpcException("Failed to get data object permissions for path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public HpcSubjectPermission getDataObjectPermission(Object authenticatedToken, String path, String userId)
			throws HpcException {
		try {
			return toHpcSubjectPermission(authenticatedToken, irodsConnection.getDataObjectAO(authenticatedToken)
					.getPermissionForDataObjectForUserName((getAbsolutePath(path)), userId), false);

		} catch (FileNotFoundException e) {
			throw new HpcException("Data object doesn't exist: " + path, HpcErrorType.INVALID_REQUEST_INPUT);

		} catch (Exception e) {
			throw new HpcException("Failed to get data object permission for user " + userId + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public HpcSubjectPermission acquireDataObjectPermission(Object authenticatedToken, String path, String userId)
			throws HpcException {
		try {
			HpcSubjectPermission hsPerm = null;
			UserFilePermission ufPerm = irodsConnection.getDataObjectAO(authenticatedToken)
					.getPermissionForDataObjectForUserName(getAbsolutePath(path), userId);
			if (null == ufPerm) {
				hsPerm = new HpcSubjectPermission();
				hsPerm.setSubject(userId);
				hsPerm.setSubjectType(HpcSubjectType.USER);
				hsPerm.setPermission(HpcPermission.NONE);
			} else {
				hsPerm = toHpcSubjectPermission(authenticatedToken, ufPerm, false);
			}

			return hsPerm;

		} catch (Exception e) {
			String msg = String.format("Failed to acquire collection permission for user [%s]: %s", userId,
					e.getMessage());
			throw new HpcException(msg, HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	@Override
	public void setDataObjectPermission(Object authenticatedToken, String path, HpcSubjectPermission permissionRequest)
			throws HpcException {
		// Validate the permission string and convert to IRODS enum.
		FilePermissionEnum permission = toIRODSFilePermissionEnum(permissionRequest.getPermission());

		// Set the permission.
		try {
			irodsConnection.getDataObjectAO(authenticatedToken).setAccessPermission(irodsConnection.getZone(),
					getAbsolutePath(path), encodeSubjectPermission(permissionRequest).getSubject(), permission);

		} catch (InvalidGroupException ige) {
			throw new HpcException(
					"Failed to set data object permission. Invalid group: " + permissionRequest.getSubject(),
					HpcErrorType.INVALID_REQUEST_INPUT, ige);

		} catch (InvalidUserException iue) {
			throw new HpcException(
					"Failed to set data object permission. "
							+ (permissionRequest.getSubjectType().equals(HpcSubjectType.USER) ? "Invalid user: "
									: "Invalid group: ")
							+ permissionRequest.getSubject(),
					HpcErrorType.INVALID_REQUEST_INPUT, iue);

		} catch (FileNotFoundException e) {
			throw new HpcException("Data object doesn't exist: " + path, HpcErrorType.INVALID_REQUEST_INPUT);

		} catch (Exception e) {
			throw new HpcException("Failed to set data object permission for path " + path + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public void addGroup(Object authenticatedToken, String groupName) throws HpcException {
		try {
			UserGroup irodsUserGroup = new UserGroup();
			irodsUserGroup.setUserGroupName(encodeGroupName(groupName));
			irodsUserGroup.setZone(irodsConnection.getZone());
			irodsConnection.getUserGroupAO(authenticatedToken).addUserGroup(irodsUserGroup);

		} catch (Exception e) {
			throw new HpcException("Failed to add a group: " + e.getMessage(), HpcErrorType.DATA_MANAGEMENT_ERROR,
					HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public void deleteGroup(Object authenticatedToken, String groupName) throws HpcException {
		try {
			irodsConnection.getUserGroupAO(authenticatedToken).removeUserGroup(encodeGroupName(groupName));

		} catch (Exception e) {
			throw new HpcException("Failed to delete a group: " + e.getMessage(), HpcErrorType.DATA_MANAGEMENT_ERROR,
					HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public boolean groupExists(Object authenticatedToken, String groupName) throws HpcException {
		try {
			List<String> groupNames = irodsConnection.getUserGroupAO(authenticatedToken)
					.findUserGroupNames(encodeGroupName(groupName), false);
			return groupNames != null ? !groupNames.isEmpty() : false;

		} catch (Exception e) {
			throw new HpcException("Failed to get a group: " + e.getMessage(), HpcErrorType.DATA_MANAGEMENT_ERROR,
					HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public void addGroupMember(Object authenticatedToken, String groupName, String userId) throws HpcException {
		try {
			irodsConnection.getUserGroupAO(authenticatedToken).addUserToGroup(encodeGroupName(groupName), userId,
					irodsConnection.getZone());

		} catch (InvalidGroupException ige) {
			throw new HpcException("Failed to add group member. Invalid group: " + groupName,
					HpcErrorType.INVALID_REQUEST_INPUT, ige);

		} catch (InvalidUserException iue) {
			throw new HpcException("Failed to add group member. Invalid user: " + userId,
					HpcErrorType.INVALID_REQUEST_INPUT, iue);

		} catch (Exception e) {
			throw new HpcException("Failed to add group member: " + e.getMessage(), HpcErrorType.DATA_MANAGEMENT_ERROR,
					HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public void deleteGroupMember(Object authenticatedToken, String groupName, String userId) throws HpcException {
		try {
			irodsConnection.getUserGroupAO(authenticatedToken).removeUserFromGroup(encodeGroupName(groupName), userId,
					irodsConnection.getZone());

		} catch (InvalidGroupException ige) {
			throw new HpcException("Failed to delete group member. Invalid group: " + groupName,
					HpcErrorType.INVALID_REQUEST_INPUT, ige);

		} catch (InvalidUserException iue) {
			throw new HpcException("Failed to delete group member. Invalid user: " + userId,
					HpcErrorType.INVALID_REQUEST_INPUT, iue);

		} catch (Exception e) {
			throw new HpcException("Failed to delete group member: " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public List<String> getGroupMembers(Object authenticatedToken, String groupName) throws HpcException {
		try {
			return toHpcUserIds(irodsConnection.getUserGroupAO(authenticatedToken)
					.listUserGroupMembers(encodeGroupName(groupName)));

		} catch (Exception e) {
			throw new HpcException("Failed to get group members: " + e.getMessage(), HpcErrorType.DATA_MANAGEMENT_ERROR,
					HpcIntegratedSystem.IRODS, e);
		}
	}

	@Override
	public String getAbsolutePath(String path) {
		if (path == null) {
			return irodsConnection.getBasePath();
		}

		if (path.startsWith(irodsConnection.getBasePath())) {
			return path;
		} else {
			return irodsConnection.getBasePath() + (path.startsWith("/") ? "" : "/") + path;
		}
	}

	@Override
	public String getRelativePath(String absolutePath) {
		if (absolutePath == null) {
			return null;
		}

		// Ensure absolute path is valid with leading '/'.
		String relativePath = getAbsolutePath(absolutePath).substring((irodsConnection.getBasePath()).length());

		// Remove trailing '/'.
		relativePath = org.springframework.util.StringUtils.trimTrailingCharacter(relativePath, '/');
		return !relativePath.isEmpty() ? relativePath : "/";
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Create directories. This Jargon API throws runtime exception if the path is
	 * invalid, so we catch it and convert to HpcException
	 *
	 * @param irodsFile The iRODS file.
	 * @throws HpcException on data management system failure.
	 */
	private void mkdirs(IRODSFile irodsFile) throws HpcException {
		boolean directoriesCreated = true;

		try {
			directoriesCreated = irodsFile.mkdirs();

		} catch (Exception e) {
			throw new HpcException("Failed to create collection: " + getRelativePath(irodsFile.getPath()),
					HpcErrorType.INVALID_REQUEST_INPUT, HpcIntegratedSystem.IRODS, e);
		}

		if (!directoriesCreated) {
			throw new HpcException("Failed to create collection (possibly insufficient permission on path): "
					+ getRelativePath(irodsFile.getPath()), HpcErrorType.INVALID_REQUEST_INPUT);
		}
	}

	/**
	 * Get Query operator enum from a String.
	 *
	 * @param operator The string
	 * @return The enum value
	 * @throws HpcException on invalid enum value.
	 */
	private QueryConditionOperators valueOf(String operator) throws HpcException {
		try {
			return QueryConditionOperators.valueOf(operator);

		} catch (Exception e) {
			throw new HpcException(
					"Invalid query operator: " + operator + ". Valid values: " + QueryConditionOperators.values(),
					HpcErrorType.INVALID_REQUEST_INPUT, e);
		}
	}

	/**
	 * Prepare an iRODS query.
	 *
	 * @param metadataQueries The HPC metadata queries.
	 * @return The iRODS query.
	 * @throws HpcException on data management system failure.
	 */
	private List<AVUQueryElement> toIRODSQuery(List<HpcMetadataQuery> metadataQueries) throws HpcException {
		List<AVUQueryElement> queryElements = new ArrayList<AVUQueryElement>();
		try {
			// Prepare the Query.
			for (HpcMetadataQuery metadataQuery : metadataQueries) {
				QueryConditionOperators operator = valueOf(metadataQuery.getOperator().value());
				queryElements.add(AVUQueryElement.instanceForValueQuery(AVUQueryPart.ATTRIBUTE, operator,
						metadataQuery.getAttribute()));
				queryElements.add(
						AVUQueryElement.instanceForValueQuery(AVUQueryPart.VALUE, operator, metadataQuery.getValue()));
			}

		} catch (JargonQueryException e) {
			throw new HpcException("Failed to get prepare iRODS query: " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}

		return queryElements;
	}

	/**
	 * Convert iRODS metadata results to HPC metadata domain objects.
	 *
	 * @param irodsMetadataEntries The iRODS metadata entries.
	 * @return A list of metadata entries.
	 */
	private List<HpcMetadataEntry> toHpcMetadata(List<MetaDataAndDomainData> irodsMetadataEntries) {
		List<HpcMetadataEntry> metadataEntries = new ArrayList<HpcMetadataEntry>();
		if (irodsMetadataEntries != null) {
			for (MetaDataAndDomainData irodsMetadataEntry : irodsMetadataEntries) {
				HpcMetadataEntry metadataEntry = new HpcMetadataEntry();
				metadataEntry.setAttribute(irodsMetadataEntry.getAvuAttribute());
				metadataEntry.setValue(irodsMetadataEntry.getAvuValue());
				String unit = irodsMetadataEntry.getAvuUnit();
				metadataEntry.setUnit(!StringUtils.isEmpty(unit) && !unit.equals(DEFAULT_METADATA_UNIT) ? unit : null);
				metadataEntries.add(metadataEntry);
			}
		}

		return metadataEntries;
	}

	/**
	 * Convert iRODS collection to HPC collection domain object. This includes the
	 * collection specified as well as direct children under that parent.
	 *
	 * @param irodsCollection The iRODS collection.
	 * @param listingEntries  A list of sub-directories and files under the
	 *                        collection.
	 * @return A collection.
	 */
	private HpcCollection toHpcCollection(Collection irodsCollection,
			List<CollectionAndDataObjectListingEntry> listingEntries) {
		if (irodsCollection == null) {
			return null;
		}

		HpcCollection hpcCollection = new HpcCollection();
		hpcCollection.setCollectionId(irodsCollection.getCollectionId());
		hpcCollection.setCollectionName(getRelativePath(irodsCollection.getCollectionName()));
		hpcCollection.setAbsolutePath(getRelativePath(irodsCollection.getAbsolutePath()));
		hpcCollection.setCollectionParentName(getRelativePath(irodsCollection.getCollectionParentName()));
		hpcCollection.setCollectionOwnerName(irodsCollection.getCollectionOwnerName());
		hpcCollection.setCollectionOwnerZone(irodsCollection.getCollectionOwnerZone());
		hpcCollection.setCollectionMapId(irodsCollection.getCollectionMapId());
		hpcCollection.setCollectionInheritance(irodsCollection.getCollectionInheritance());
		hpcCollection.setComments(irodsCollection.getComments());
		hpcCollection.setInfo1(irodsCollection.getInfo1());
		hpcCollection.setInfo2(irodsCollection.getInfo2());
		hpcCollection.setSpecColType(irodsCollection.getSpecColType().toString());

		Calendar createdAt = Calendar.getInstance();
		createdAt.setTime(irodsCollection.getCreatedAt());
		hpcCollection.setCreatedAt(createdAt);

		if (listingEntries != null) {
			for (CollectionAndDataObjectListingEntry listingEntry : listingEntries) {
				HpcCollectionListingEntry hpcCollectionListingEntry = new HpcCollectionListingEntry();
				hpcCollectionListingEntry.setId(listingEntry.getId());
				hpcCollectionListingEntry.setPath(getRelativePath(listingEntry.getFormattedAbsolutePath()));
				if (listingEntry.isCollection()) {
					hpcCollection.getSubCollections().add(hpcCollectionListingEntry);
				} else if (listingEntry.isDataObject()) {
					hpcCollection.getDataObjects().add(hpcCollectionListingEntry);
				} else {
					logger.error("Unxpected listing entry type: " + listingEntry.getObjectType());
				}
			}
		}

		return hpcCollection;
	}

	/**
	 * Convert list of children of an iRODS collection to HPC collection domain
	 * object. This does not include information about the parent collection.
	 *
	 * @param listingEntries A list of sub-directories and files under the
	 *                       collection.
	 * @return A collection.
	 */
	private HpcCollection toHpcCollectionChildren(List<CollectionAndDataObjectListingEntry> listingEntries) {

		HpcCollection hpcCollection = new HpcCollection();

		if (listingEntries != null) {
			for (CollectionAndDataObjectListingEntry listingEntry : listingEntries) {
				HpcCollectionListingEntry hpcCollectionListingEntry = new HpcCollectionListingEntry();
				hpcCollectionListingEntry.setId(listingEntry.getId());
				hpcCollectionListingEntry.setPath(getRelativePath(listingEntry.getFormattedAbsolutePath()));
				if (listingEntry.isCollection()) {
					hpcCollection.getSubCollections().add(hpcCollectionListingEntry);
				} else if (listingEntry.isDataObject()) {
					hpcCollection.getDataObjects().add(hpcCollectionListingEntry);
				} else {
					logger.error("Unxpected listing entry type: " + listingEntry.getObjectType());
				}
			}
		}

		return hpcCollection;
	}

	/**
	 * Convert iRODS data object to HPC data object domain-object.
	 *
	 * @param irodsDataObject The iRODS data object.
	 * @return A data object.
	 */
	private HpcDataObject toHpcDataObject(DataObject irodsDataObject) {
		if (irodsDataObject == null) {
			return null;
		}

		HpcDataObject hpcDataObject = new HpcDataObject();
		hpcDataObject.setId(irodsDataObject.getId());
		hpcDataObject.setCollectionId(irodsDataObject.getCollectionId());
		hpcDataObject.setCollectionName(getRelativePath(irodsDataObject.getCollectionName()));
		hpcDataObject.setAbsolutePath(getRelativePath(irodsDataObject.getAbsolutePath()));
		hpcDataObject.setDataOwnerName(irodsDataObject.getDataOwnerName());

		return hpcDataObject;
	}

	/**
	 * Convert an iRODS user type to HPC user role.
	 *
	 * @param irodsUserType The iRODS user type.
	 * @return The HPC user role.
	 */
	private HpcUserRole toHpcUserRole(UserTypeEnum irodsUserType) {
		switch (irodsUserType) {
		case RODS_ADMIN:
			return HpcUserRole.SYSTEM_ADMIN;
		case RODS_USER:
			return HpcUserRole.USER;
		case GROUP_ADMIN:
			return HpcUserRole.GROUP_ADMIN;
		default:
			return HpcUserRole.NONE;
		}
	}

	/**
	 * Convert an HPC user role to iRODS user type.
	 *
	 * @param userRole The user role
	 * @return The iRODS user type.
	 */
	private UserTypeEnum toIRODSUserType(HpcUserRole userRole) {
		switch (userRole) {
		case SYSTEM_ADMIN:
			return UserTypeEnum.RODS_ADMIN;
		case USER:
			return UserTypeEnum.RODS_USER;
		case GROUP_ADMIN:
			return UserTypeEnum.GROUP_ADMIN;
		default:
			return UserTypeEnum.RODS_UNKNOWN;
		}
	}

	/**
	 * Get an iRODS user by account name
	 *
	 * @param authenticatedToken An authenticated token.
	 * @param username           The iRODS account name.
	 * @return User or null if not found.
	 * @throws HpcException on iRODS failure.
	 */
	private User getUser(Object authenticatedToken, String username) throws HpcException {
		try {
			return irodsConnection.getUserAO(authenticatedToken).findByName(username);

		} catch (DataNotFoundException dnf) {
			// User not found.
			return null;

		} catch (Exception e) {
			throw new HpcException("Failed to get user: " + username + ". " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, null, e);
		}
	}

	/**
	 * Get a parent path file.
	 *
	 * @param authenticatedToken An authenticated token.
	 * @param path               The path.
	 * @return The parent file.
	 * @throws HpcException on data management system failure.
	 */
	private IRODSFile getParentPath(Object authenticatedToken, String path) throws HpcException {
		if (path.equals(irodsConnection.getBasePath())) {
			return null;
		}

		try {
			IRODSFileFactory irodsFileFactory = irodsConnection.getIRODSFileFactory(authenticatedToken);
			IRODSFile file = irodsFileFactory.instanceIRODSFile(getAbsolutePath(path));
			return irodsFileFactory.instanceIRODSFile(file.getParent());

		} catch (InvalidInputParameterException ex) {
			return null;

		} catch (JargonException e) {
			throw new HpcException("Failed to get a parent path" + e.getMessage(), HpcErrorType.DATA_MANAGEMENT_ERROR,
					HpcIntegratedSystem.IRODS, e);
		}
	}

	/**
	 * Convert a list of iRODS user permission to list of HPC entity permission.
	 *
	 * @param authenticatedToken   An authenticated token.
	 * @param irodsUserPermissions The iRODS user permissions.
	 * @return A list of HPC subject permissions.
	 * @throws HpcException on data management system failure.
	 */
	private List<HpcSubjectPermission> toHpcSubjectPermissions(Object authenticatedToken,
			List<UserFilePermission> irodsUserPermissions) throws HpcException {
		if (irodsUserPermissions == null) {
			return null;
		}

		List<HpcSubjectPermission> hpcSubjectPermissions = new ArrayList<>();
		for (UserFilePermission irodsUserPermission : irodsUserPermissions) {
			HpcSubjectPermission hpcSubjectPermission = toHpcSubjectPermission(authenticatedToken, irodsUserPermission,
					true);
			if (hpcSubjectPermission != null) {
				hpcSubjectPermissions.add(hpcSubjectPermission);
			}
		}

		return hpcSubjectPermissions;
	}

	/**
	 * Convert an iRODS user file permission to HPC subject permission
	 *
	 * @param authenticatedToken  An authenticated token.
	 * @param irodsUserPermission The iRODS user permission.
	 * @param checkGroup          If set to true, exclude individual user-ids that
	 *                            are returned as groups.
	 * @return An HPC subject permission.
	 * @throws HpcException on data management system failure.
	 */
	private HpcSubjectPermission toHpcSubjectPermission(Object authenticatedToken,
			UserFilePermission irodsUserPermission, boolean checkGroup) throws HpcException {
		if (irodsUserPermission == null) {
			return null;
		}

		HpcSubjectPermission hpcSubjectPermission = new HpcSubjectPermission();
		hpcSubjectPermission.setPermission(toHpcPermission(irodsUserPermission.getFilePermissionEnum()));
		hpcSubjectPermission.setSubject(irodsUserPermission.getUserName());
		// The IRODS user-type determines the HPC subject-type.
		if (irodsUserPermission.getUserType().equals(UserTypeEnum.RODS_GROUP)) {
			if (checkGroup && !groupExists(authenticatedToken, irodsUserPermission.getUserName())) {
				// For collections, IRODS return individual user-id as groups (RODS_GROUP).
				// This is possibly a defect in the Jargon API or the IRODS security schema.
				// As a workaround, we confirm the 'subject' is a group.
				return null;
			}
			hpcSubjectPermission.setSubjectType(HpcSubjectType.GROUP);
			hpcSubjectPermission.setSubject(decodeGroupName(hpcSubjectPermission.getSubject()));

		} else {
			hpcSubjectPermission.setSubjectType(HpcSubjectType.USER);
		}
		return hpcSubjectPermission;
	}

	/**
	 * Convert a list of iRODS users to list of HPC user ids.
	 *
	 * @param irodsUsers The iRODS users.
	 * @return A list of HPC user ids.
	 */
	private List<String> toHpcUserIds(List<User> irodsUsers) {
		if (irodsUsers == null) {
			return null;
		}

		List<String> hpcUserIds = new ArrayList<>();
		for (User irodsUser : irodsUsers) {
			hpcUserIds.add(irodsUser.getName());
		}

		return hpcUserIds;
	}

	/**
	 * Convert HPC permission enum to irods permission enum.
	 *
	 * @param permission The HPC permission enum.
	 * @return The IRODS file permission enum.
	 * @throws HpcException if failed to map the input string to an enum value.
	 */
	private FilePermissionEnum toIRODSFilePermissionEnum(HpcPermission permission) throws HpcException {
		switch (permission) {
		case OWN:
			return FilePermissionEnum.OWN;
		case READ:
			return FilePermissionEnum.READ;
		case WRITE:
			return FilePermissionEnum.WRITE;
		case NONE:
			return FilePermissionEnum.NONE;
		default:
			throw new HpcException("Permission value not supported: " + permission.toString(),
					HpcErrorType.UNEXPECTED_ERROR);
		}
	}

	/**
	 * Convert irods permission enum to Hpc permission enum.
	 *
	 * @param iRodsPermission The iRODS permission.
	 * @return The HPC permission enum.
	 * @throws HpcException if failed to map the enums
	 */
	private HpcPermission toHpcPermission(FilePermissionEnum iRodsPermission) throws HpcException {
		switch (iRodsPermission) {
		case OWN:
			return HpcPermission.OWN;
		case READ:
			return HpcPermission.READ;
		case WRITE:
			return HpcPermission.WRITE;
		case NONE:
			return HpcPermission.NONE;
		default:
			throw new HpcException("iRODS permission not supported: " + iRodsPermission.toString(),
					HpcErrorType.UNEXPECTED_ERROR);
		}
	}

	/**
	 * Close an open IRODSFile.
	 *
	 * @param file The file to close
	 * @throws HpcException if the file could not be closed
	 */
	private void closeIRODSFile(IRODSFile file) throws HpcException {
		try {
			if (file != null && file.exists()) {
				file.close();
			}
		} catch (JargonException e) {
			throw new HpcException("Failed to close file at " + file.getAbsolutePath() + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	/**
	 * Update newly created IRODS account.
	 *
	 * @param authenticatedToken the authenticatedToken
	 * @param name               the user name
	 * @throws HpcException if update fails
	 */
	private void updateNewUserAccount(Object authenticatedToken, String name) throws HpcException {
		try {
			irodsConnection.getUserAO(authenticatedToken).changeAUserPasswordByAnAdmin(name,
					irodsConnection.getUserKey(name));
		} catch (NoSuchAlgorithmException | JargonException e) {
			deleteUser(authenticatedToken, name);
			throw new HpcException("Failed to update new user " + name + ": " + e.getMessage(),
					HpcErrorType.DATA_MANAGEMENT_ERROR, HpcIntegratedSystem.IRODS, e);
		}
	}

	/**
	 * iRODS not allowing spaces in group names. Encode group name by replacing
	 * spaces with a sequence of characters representing 'space.
	 *
	 * @param subjectPermission Encode the group name in this subject permission.
	 * @return Encoded subject permission object.
	 */
	private HpcSubjectPermission encodeSubjectPermission(HpcSubjectPermission subjectPermission) {
		if (Optional.ofNullable(subjectPermission.getSubjectType()).orElse(HpcSubjectType.USER)
				.equals(HpcSubjectType.GROUP)) {
			HpcSubjectPermission encodedSubjectPermission = new HpcSubjectPermission();
			encodedSubjectPermission.setSubject(encodeGroupName(subjectPermission.getSubject()));
			encodedSubjectPermission.setSubjectType(HpcSubjectType.GROUP);
			encodedSubjectPermission.setPermission(subjectPermission.getPermission());

			return encodedSubjectPermission;
		}

		return subjectPermission;
	}
}
