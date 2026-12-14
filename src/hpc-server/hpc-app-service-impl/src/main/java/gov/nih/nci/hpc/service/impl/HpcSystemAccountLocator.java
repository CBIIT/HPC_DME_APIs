/**
 * HpcSystemAccountLocator.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.service.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import gov.nih.nci.hpc.dao.HpcGlobusTransferTaskDAO;
import gov.nih.nci.hpc.dao.HpcSystemAccountDAO;
import gov.nih.nci.hpc.dao.HpcTrinoConnectionDAO;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccount;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccountProperty;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.integration.HpcSecretsProxy;

/**
 * HPC System Account Locator.
 *
 * <p>Loads the system accounts from the DB. The credentials of the AWS account(s) and of Trino are
 * read from the secrets store (they are never read from or written to the DB or properties).
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcSystemAccountLocator {

	protected static class PooledSystemAccountWrapper {

		private HpcIntegratedSystemAccount systemAccount;

		protected PooledSystemAccountWrapper(HpcIntegratedSystemAccount pAccount) {
			this.systemAccount = pAccount;
		}

		protected PooledSystemAccountWrapper() {
			this(null);
		}

		protected HpcIntegratedSystemAccount getSystemAccount() {
			return systemAccount;
		}

		protected void setSystemAccount(HpcIntegratedSystemAccount pAccount) {
			systemAccount = pAccount;
		}

	}

	private static final String DOC_CLASSIFIER_DEFAULT = "DEFAULT";
	private static final String PROPERTY_NAME_CLASSIFIER = "classifier";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//
	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// singularSystemAccounts contains data about system accounts for which there is
	// only 1
	// account per system. Replaced (not modified) on reload.
	private volatile Map<HpcIntegratedSystem, HpcIntegratedSystemAccount> singularSystemAccounts = new ConcurrentHashMap<HpcIntegratedSystem, HpcIntegratedSystemAccount>();

	// Map data transfer type to a 'credentials' structure.

	// singularDataTransferAccounts contains data about system accounts for data
	// transfer for which
	// there is only 1 account per data transfer type. Replaced (not modified) on reload.
	private volatile Map<HpcDataTransferType, HpcIntegratedSystemAccount> singularDataTransferAccounts = new ConcurrentHashMap<HpcDataTransferType, HpcIntegratedSystemAccount>();

	// multiDataTransferAccounts contains data about system accounts for data
	// transfer for which
	// there are more than 1 account per data transfer type. Replaced (not modified) on reload.
	private volatile Map<HpcDataTransferType, Map<String, List<PooledSystemAccountWrapper>>> multiDataTransferAccounts = new ConcurrentHashMap<HpcDataTransferType, Map<String, List<PooledSystemAccountWrapper>>>();

	// System Accounts DAO
	@Autowired
	HpcSystemAccountDAO systemAccountDAO = null;
	
	// Globus Transfer DAO
	@Autowired
	HpcGlobusTransferTaskDAO globusTransferDAO = null;

	@Autowired
	HpcDataManagementConfigurationLocator dataMgmtConfigLocator = null;

	// The secrets store proxy (AWS and Trino credentials).
	@Autowired
	HpcSecretsProxy secretsProxy = null;

	// The Trino connection DAO (applies the Trino credentials to the connection pool).
	@Autowired
	HpcTrinoConnectionDAO trinoConnectionDAO = null;

	// Flag indicating whether Trino is available (if not, the Trino secret is not read).
	@Value("${hpc.dao.trino.available:true}")
	private Boolean trinoAvailable = null;

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Default Constructor for spring dependency injection. */
	private HpcSystemAccountLocator() {
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	/**
	 * Reload the system accounts. Called by Spring as init-method, and after a system account is
	 * registered. New maps are built from the DB, the AWS account(s) credentials are replaced with
	 * the AWS secret (if an AWS account is configured), the Trino secret is applied to the Trino
	 * connection pool (if Trino is available), and only then the new maps are published. On any
	 * failure, the previously published maps remain in use.
	 *
	 * @throws HpcException If the system accounts can't be loaded, a secret can't be read or is
	 *                      invalid, or the Trino connection fails.
	 */
	public synchronized void reload() throws HpcException {
		final Map<HpcIntegratedSystem, HpcIntegratedSystemAccount> newSingularSystemAccounts = initSystemAccountsData();
		final Map<HpcDataTransferType, HpcIntegratedSystemAccount> newSingularDataTransferAccounts = new ConcurrentHashMap<>();
		final Map<HpcDataTransferType, Map<String, List<PooledSystemAccountWrapper>>> newMultiDataTransferAccounts = new ConcurrentHashMap<>();
		initDataTransferAccountsData(newSingularDataTransferAccounts, newMultiDataTransferAccounts);

		// Replace the AWS account(s) credentials with the AWS secret.
		final List<HpcIntegratedSystemAccount> awsAccounts = new ArrayList<>();
		newSingularSystemAccounts.values().forEach(account -> addIfAws(account, awsAccounts));
		newSingularDataTransferAccounts.values().forEach(account -> addIfAws(account, awsAccounts));
		newMultiDataTransferAccounts.values().forEach(classifierMap -> classifierMap.values()
				.forEach(pool -> pool.forEach(wrapper -> addIfAws(wrapper.getSystemAccount(), awsAccounts))));
		if (!awsAccounts.isEmpty()) {
			final HpcIntegratedSystemAccount awsCredentials = secretsProxy
					.getSystemAccountCredentials(HpcIntegratedSystem.AWS);
			awsAccounts.forEach(account -> {
				account.setUsername(awsCredentials.getUsername());
				account.setPassword(awsCredentials.getPassword());
			});
		}

		// Apply the Trino secret to the Trino connection pool.
		if (Boolean.FALSE.equals(trinoAvailable)) {
			logger.info("Trino is not available. Skipping Trino credentials and connection test");
		} else {
			final HpcIntegratedSystemAccount trinoCredentials = secretsProxy
					.getSystemAccountCredentials(HpcIntegratedSystem.TRINO);
			trinoConnectionDAO.connect(trinoCredentials.getUsername(), trinoCredentials.getPassword());
		}

		// Publish the new maps.
		singularSystemAccounts = newSingularSystemAccounts;
		singularDataTransferAccounts = newSingularDataTransferAccounts;
		multiDataTransferAccounts = newMultiDataTransferAccounts;

		this.dataMgmtConfigLocator.reload();
	}

	/**
	 * Get system account.
	 *
	 * @param system The system to get the account for
	 * @return The system account if found, or null otherwise.
	 * @throws HpcException on service failure.
	 */
	public HpcIntegratedSystemAccount getSystemAccount(HpcIntegratedSystem system) throws HpcException {
		HpcIntegratedSystemAccount retSysAcct = null;

		if (null != singularSystemAccounts.get(system)) {
			retSysAcct = singularSystemAccounts.get(system);
		} else {
			throw new HpcException(String.format(
					"Call to get data for exactly one system account for integrated system of %s could not be resolved.",
					system.value()), HpcErrorType.UNEXPECTED_ERROR);
		}

		return retSysAcct;
	}

	/**
	 * Get system account by data transfer type and DOC classifier
	 *
	 * @param dataTransferType    The data transfer type associated with the
	 *                            requested system account.
	 * @param hpcDataMgmtConfigId The ID of specific data management configuration.
	 * @return The system account if found, or null otherwise.
	 * @throws HpcException on service failure.
	 */
	public HpcIntegratedSystemAccount getSystemAccount(HpcDataTransferType dataTransferType, String hpcDataMgmtConfigId)
			throws HpcException {
		HpcIntegratedSystemAccount retSysAcct = null;

		if (null != singularDataTransferAccounts.get(dataTransferType)) {
			retSysAcct = singularDataTransferAccounts.get(dataTransferType);
		} else if (null != multiDataTransferAccounts.get(dataTransferType)) {
			// Assumption: GLOBUS is 1 and only data transfer type having multiple system
			// accounts supporting it
			retSysAcct = obtainPooledGlobusAppAcctInfo(hpcDataMgmtConfigId);
		}

		return retSysAcct;
	}

	/**
	 * Get the number of configured pooled system accounts for the given data management configuration.
	 *
	 * @param hpcDataMgmtConfigId The ID of specific data management configuration.
	 * @return The number of pooled system accounts.
	 * @throws HpcException on service failure.
	 */
	public int getSystemAccountCount(String hpcDataMgmtConfigId) throws HpcException {

		List<PooledSystemAccountWrapper> pool = accessProperPool(hpcDataMgmtConfigId);
		return pool != null ? pool.size() : 0;
	}


	/**
	 * Build the system accounts map (systems with exactly one account) from the DB.
	 *
	 * @return A new map of integrated system to its account.
	 * @throws HpcException If the system accounts can't be loaded.
	 */
	private Map<HpcIntegratedSystem, HpcIntegratedSystemAccount> initSystemAccountsData() throws HpcException {
		final Map<HpcIntegratedSystem, HpcIntegratedSystemAccount> systemAccounts = new ConcurrentHashMap<>();
		for (HpcIntegratedSystem system : HpcIntegratedSystem.values()) {
			// Get the data transfer system account.
			final List<HpcIntegratedSystemAccount> accounts = systemAccountDAO.getSystemAccount(system);
			if (accounts != null && accounts.size() == 1) {
				systemAccounts.put(system, accounts.get(0));
			}
		}
		return systemAccounts;
	}

	/**
	 * Populate the given data transfer accounts maps from the DB.
	 *
	 * @param singularAccounts The map to populate with data transfer types that have exactly one
	 *                         account.
	 * @param multiAccounts    The map to populate with data transfer types that have pooled
	 *                         accounts.
	 * @throws HpcException If the system accounts can't be loaded.
	 */
	private void initDataTransferAccountsData(Map<HpcDataTransferType, HpcIntegratedSystemAccount> singularAccounts,
			Map<HpcDataTransferType, Map<String, List<PooledSystemAccountWrapper>>> multiAccounts)
			throws HpcException {
		for (HpcDataTransferType dataTransferType : HpcDataTransferType.values()) {
			// Get the data transfer system account.
			final List<HpcIntegratedSystemAccount> accounts = systemAccountDAO.getSystemAccount(dataTransferType);
			if (accounts != null && accounts.size() == 1) {
				singularAccounts.put(dataTransferType, accounts.get(0));
			} else if (accounts != null && accounts.size() > 1) {
				initMultiDataTransferAccountsMap(dataTransferType, accounts, multiAccounts);
			}
		}
	}

	/**
	 * Populate the given data transfer accounts map for a transfer type that involves shared/pooled
	 * accounts, grouped by the accounts' classifier.
	 *
	 * @param transferType  The data transfer type.
	 * @param theAccts      The accounts of the data transfer type.
	 * @param multiAccounts The map to populate.
	 */
	private void initMultiDataTransferAccountsMap(HpcDataTransferType transferType,
			List<HpcIntegratedSystemAccount> theAccts,
			Map<HpcDataTransferType, Map<String, List<PooledSystemAccountWrapper>>> multiAccounts) {
		final Map<String, List<PooledSystemAccountWrapper>> classifier2ListMap = multiAccounts
				.computeIfAbsent(transferType, type -> new ConcurrentHashMap<String, List<PooledSystemAccountWrapper>>());
		for (HpcIntegratedSystemAccount someAcct : theAccts) {
			final String classifierValue = fetchSysAcctPropertyValue(someAcct, PROPERTY_NAME_CLASSIFIER);
			if (null == classifierValue) {
				// no classifier property so do nothing with this system account as classifier
				// indicates which
				// pool (or bucket) it belongs in
			} else {
				if (null == classifier2ListMap.get(classifierValue)) {
					classifier2ListMap.put(classifierValue, new ArrayList<PooledSystemAccountWrapper>());
				}
				classifier2ListMap.get(classifierValue).add(new PooledSystemAccountWrapper(someAcct));
			}
		}
	}

	/**
	 * Add an account to a list if it is an AWS account.
	 *
	 * @param account     The account.
	 * @param awsAccounts The list of AWS accounts.
	 */
	private void addIfAws(HpcIntegratedSystemAccount account, List<HpcIntegratedSystemAccount> awsAccounts) {
		if (account != null && HpcIntegratedSystem.AWS.equals(account.getIntegratedSystem())) {
			awsAccounts.add(account);
		}
	}

	// Logic for selecting which "pool" of Globus app accounts to utilize based on
	// HPC Data Mgmt
	// Configuration ID
	private List<PooledSystemAccountWrapper> accessProperPool(String hpcDataMgmtConfigId) throws HpcException {
		logger.info(
				String.format("accessProperPool: entered with received hpcDataMgmtConfigId = %s", hpcDataMgmtConfigId));
		String docClassifier = null;
		final Map<String, List<PooledSystemAccountWrapper>> classifier2PoolMap = multiDataTransferAccounts
				.get(HpcDataTransferType.GLOBUS);
		final HpcDataManagementConfiguration dmConfig = this.dataMgmtConfigLocator.get(hpcDataMgmtConfigId);

		if (null == dmConfig) {
			logger.info(String.format(
					"accessProperPool: determined no data mgmt configuration matches, apply default classifier %s",
					DOC_CLASSIFIER_DEFAULT));
			// If no matching Data Mgmt Config, then use default classifier
			docClassifier = DOC_CLASSIFIER_DEFAULT;
		} else {
			// If matching Data Mgmt Config, then determine if that Config's DOC is a key in
			// the map.
			// If so, use the DOC as the classifier key into the map; otherwise, use the
			// default classifier.
			docClassifier = classifier2PoolMap.containsKey(dmConfig.getDoc()) ? dmConfig.getDoc()
					: DOC_CLASSIFIER_DEFAULT;
			logger.info(String.format("accessProperPool: DOC is %s, DOC classifier to use is %s", dmConfig.getDoc(),
					docClassifier));
		}
		final List<PooledSystemAccountWrapper> retProperPool = classifier2PoolMap.get(docClassifier);
		logger.info("accessProperPool: about to return");

		return retProperPool;
	}

	private HpcIntegratedSystemAccount obtainPooledGlobusAppAcctInfo(String hpcDataMgmtConfigId) throws HpcException {
		logger.info(String.format("obtainPooledGlobusAppAcctInfo: received hpcDataMgmtConfigId = %s.",
				hpcDataMgmtConfigId));
		final List<PooledSystemAccountWrapper> theGlobusAcctsPool = accessProperPool(hpcDataMgmtConfigId);

		// Choose PooledSystemAccountWrapper instance from pool that has least active tasks from DB
		final PooledSystemAccountWrapper wrapperObj = selectLeastUsedGlobusAccount(theGlobusAcctsPool);
		if (null == wrapperObj) {
			throw new HpcException("Unable to obtain Globus app account credentials from pool",
					HpcErrorType.UNEXPECTED_ERROR);
		} else {
			final HpcIntegratedSystemAccount retSysAcct = wrapperObj.getSystemAccount();
			logger.info(String.format(
					"obtainPooledGlobusAppAcctInfo: successfully acquired Globus app account having client ID of %s, about to return.",
					retSysAcct.getUsername()));
			return retSysAcct;
		}
	}

	private PooledSystemAccountWrapper selectLeastUsedGlobusAccount(
			List<PooledSystemAccountWrapper> theGlobusAcctsPool) throws HpcException {
		// Obtain the list of currently used Globus accounts ordered by least used from DB
		List<String> usedAccounts = globusTransferDAO.getGlobusAccountsUsed();
		// Iterate over the accounts in the pool to see if there is any that are not used
		for (PooledSystemAccountWrapper accountFromPool: theGlobusAcctsPool) {
			if(usedAccounts == null || usedAccounts.isEmpty())
				return accountFromPool;
			if(!usedAccounts.contains(accountFromPool.getSystemAccount().getUsername()))
				return accountFromPool;
		}
		// If all accounts are used, return the least used
		for (String usedAccount: usedAccounts) {
			Optional<PooledSystemAccountWrapper> account = theGlobusAcctsPool.stream().filter(o -> o.getSystemAccount().getUsername().equals(usedAccount)).findFirst();
			if(account != null)
				return account.orElse(null);
		}
		return null;
	}

	private String fetchSysAcctPropertyValue(HpcIntegratedSystemAccount someAcct, String propertyName) {
		String retPropVal = null;
		final List<HpcIntegratedSystemAccountProperty> allProps = someAcct.getProperties();
		for (HpcIntegratedSystemAccountProperty someProp : allProps) {
			if (propertyName.equals(someProp.getName())) {
				retPropVal = someProp.getValue();
				break;
			}
		}
		return retPropVal;
	}
}
