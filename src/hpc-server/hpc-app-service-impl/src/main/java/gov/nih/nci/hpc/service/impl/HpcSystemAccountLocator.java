/**
 * HpcSystemAccountLocator.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.service.impl;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedRuntimeException;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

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
import gov.nih.nci.hpc.util.HpcSqlExceptionDiagnostics;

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

	/**
	 * A snapshot of the system accounts maps. Published as one unit on reload (the maps are not
	 * modified after publication), so a reader never mixes maps from different reloads.
	 */
	private static final class SystemAccounts {

		// System accounts for which there is only 1 account per system.
		private final Map<HpcIntegratedSystem, HpcIntegratedSystemAccount> singularSystemAccounts;

		// System accounts for data transfer for which there is only 1 account per data transfer type.
		private final Map<HpcDataTransferType, HpcIntegratedSystemAccount> singularDataTransferAccounts;

		// System accounts for data transfer for which there are more than 1 account per data transfer
		// type, grouped by classifier.
		private final Map<HpcDataTransferType, Map<String, List<PooledSystemAccountWrapper>>> multiDataTransferAccounts;

		/**
		 * Constructor.
		 *
		 * @param singularSystemAccounts       The system accounts with 1 account per system.
		 * @param singularDataTransferAccounts The data transfer accounts with 1 account per type.
		 * @param multiDataTransferAccounts    The pooled data transfer accounts by type and classifier.
		 */
		private SystemAccounts(Map<HpcIntegratedSystem, HpcIntegratedSystemAccount> singularSystemAccounts,
				Map<HpcDataTransferType, HpcIntegratedSystemAccount> singularDataTransferAccounts,
				Map<HpcDataTransferType, Map<String, List<PooledSystemAccountWrapper>>> multiDataTransferAccounts) {
			this.singularSystemAccounts = singularSystemAccounts;
			this.singularDataTransferAccounts = singularDataTransferAccounts;
			this.multiDataTransferAccounts = multiDataTransferAccounts;
		}
	}

	/**
	 * A prepared reload: everything that can fail (reading the DB and the secrets, the Trino test
	 * query and validating the data management configurations) is done, and nothing is published.
	 * Applying it can't fail.
	 */
	private static final class PreparedReload {

		// The new system accounts snapshot.
		private final SystemAccounts systemAccounts;

		// The verified Trino credentials, or null if Trino is not available. Never logged.
		private final HpcIntegratedSystemAccount trinoCredentials;

		// The loaded and validated data management configurations.
		private final HpcDataManagementConfigurationLocator.Configurations configurations;

		/**
		 * Constructor.
		 *
		 * @param systemAccounts   The new system accounts snapshot.
		 * @param trinoCredentials The verified Trino credentials, or null if Trino is not available.
		 * @param configurations   The loaded and validated data management configurations.
		 */
		private PreparedReload(SystemAccounts systemAccounts, HpcIntegratedSystemAccount trinoCredentials,
				HpcDataManagementConfigurationLocator.Configurations configurations) {
			this.systemAccounts = systemAccounts;
			this.trinoCredentials = trinoCredentials;
			this.configurations = configurations;
		}
	}

	/** A write of system accounts to the DB, run in the transaction of writeAndReload. */
	@FunctionalInterface
	public interface SystemAccountsWrite {
		/**
		 * Write the system account changes to the DB.
		 *
		 * @throws HpcException If the write fails.
		 */
		void write() throws HpcException;
	}

	/** Carries an HpcException out of the transaction callback, so the transaction rolls back. */
	private static final class RollbackException extends RuntimeException {

		private static final long serialVersionUID = 1L;

		// The exception that caused the rollback.
		private final HpcException hpcException;

		/**
		 * Constructor.
		 *
		 * @param hpcException The exception that caused the rollback.
		 */
		private RollbackException(HpcException hpcException) {
			super(null, null, false, false);
			this.hpcException = hpcException;
		}
	}

	private static final String DOC_CLASSIFIER_DEFAULT = "DEFAULT";
	private static final String PROPERTY_NAME_CLASSIFIER = "classifier";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//
	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// The published system accounts (singular system, singular data transfer and pooled data
	// transfer accounts). Replaced as a whole (not modified) on reload; readers capture it once.
	private volatile SystemAccounts systemAccounts = new SystemAccounts(new ConcurrentHashMap<>(),
			new ConcurrentHashMap<>(), new ConcurrentHashMap<>());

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

	// The Oracle transaction template: a system account write and the reload that follows it commit
	// or roll back together.
	@Autowired
	@Qualifier("hpcOracleTransactionTemplate")
	TransactionTemplate oracleTransactionTemplate = null;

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
	 * Reload the system accounts. Called by Spring as init-method. New maps are built from the DB,
	 * the AWS account(s) credentials are replaced with the AWS secret (if an AWS account is
	 * configured), the Trino secret is verified with a test query (if Trino is available and the
	 * pool doesn't already use these credentials: at startup and when they changed), and the data
	 * management configurations are loaded and validated. Only then are the Trino credentials
	 * applied to the Trino data source, and the new maps and configurations published. The shared
	 * reload lock serializes writers, while the publication lock is held only for the paired snapshot
	 * swap so readers can continue using the last published state during preparation. If preparation
	 * fails, the previous maps, configurations and Trino connection pool remain in use.
	 *
	 * @throws HpcException If the system accounts or the data management configurations can't be
	 *                      loaded, a secret can't be read or is invalid, or the Trino test query
	 *                      fails.
	 */
	public void reload() throws HpcException {
		synchronized (HpcDataManagementConfigurationLocator.RELOAD_LOCK) {
			apply(prepareReload());
		}
	}

	/**
	 * Write system account changes to the DB and reload the system accounts, in one Oracle
	 * transaction. The reload is prepared (as in reload) on the transaction's connection, so it
	 * includes the write; it is applied only after the commit, and applying it can't fail. If the
	 * write, preparing the reload (loading the accounts or configurations, reading a secret, the Trino
	 * test query) or the commit fails, the write is rolled back and the previously published maps,
	 * configurations and Trino connection pool remain in use, so a retry starts from the same state.
	 * The shared reload lock serializes preparation and commit with independent configuration
	 * reloads. Readers continue using the previous published snapshots until the committed reload
	 * is published.
	 *
	 * @param write The DB write.
	 * @throws HpcException If the write, preparing the reload or the transaction fails.
	 */
	public void writeAndReload(SystemAccountsWrite write) throws HpcException {
		synchronized (HpcDataManagementConfigurationLocator.RELOAD_LOCK) {
			final PreparedReload prepared;
			try {
				prepared = oracleTransactionTemplate.execute(status -> {
					try {
						write.write();
						return prepareReload();
					} catch (HpcException e) {
						throw new RollbackException(e);
					}
				});
			} catch (RollbackException e) {
				throw e.hpcException;
			} catch (TransactionException | DataAccessException e) {
				// A commit or rollback failure is a TransactionException or, translated by the
				// JdbcTransactionManager, a DataAccessException. The driver exception is not included: its
				// message may contain connection details.
				logger.error("System accounts transaction failed ({})", describe(e));
				throw new HpcException("Failed to save the system account: the DB transaction failed",
						HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE);
			}
			apply(prepared);
		}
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
		final Map<HpcIntegratedSystem, HpcIntegratedSystemAccount> singularSystemAccounts = systemAccounts.singularSystemAccounts;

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
		final SystemAccounts accounts;
		final HpcDataManagementConfigurationLocator.Configurations configurations;
		synchronized (HpcDataManagementConfigurationLocator.PUBLICATION_LOCK) {
			accounts = systemAccounts;
			configurations = dataMgmtConfigLocator.snapshot();
		}

		HpcIntegratedSystemAccount retSysAcct = null;
		if (null != accounts.singularDataTransferAccounts.get(dataTransferType)) {
			retSysAcct = accounts.singularDataTransferAccounts.get(dataTransferType);
		} else if (null != accounts.multiDataTransferAccounts.get(dataTransferType)) {
			// Assumption: GLOBUS is 1 and only data transfer type having multiple system
			// accounts supporting it
			retSysAcct = obtainPooledGlobusAppAcctInfo(accounts, configurations, hpcDataMgmtConfigId);
		}
		return retSysAcct;
	}

	/**
	 * Get the number of configured Globus accounts for the given data management configuration. A
	 * single configured Globus account is returned directly rather than stored in a pool.
	 *
	 * @param hpcDataMgmtConfigId The ID of specific data management configuration.
	 * @return The number of pooled system accounts.
	 * @throws HpcException on service failure.
	 */
	public int getSystemAccountCount(String hpcDataMgmtConfigId) throws HpcException {
		final SystemAccounts accounts;
		final HpcDataManagementConfigurationLocator.Configurations configurations;
		synchronized (HpcDataManagementConfigurationLocator.PUBLICATION_LOCK) {
			accounts = systemAccounts;
			configurations = dataMgmtConfigLocator.snapshot();
		}
		if (accounts.singularDataTransferAccounts.containsKey(HpcDataTransferType.GLOBUS)) {
			return 1;
		}
		if (!accounts.multiDataTransferAccounts.containsKey(HpcDataTransferType.GLOBUS)) {
			return 0;
		}
		List<PooledSystemAccountWrapper> pool = accessProperPool(accounts, configurations, hpcDataMgmtConfigId);
		return pool != null ? pool.size() : 0;
	}


	/**
	 * Prepare a reload: build the system accounts maps from the DB, replace the AWS account(s)
	 * credentials with the AWS secret (if an AWS account is configured), verify the Trino secret with
	 * a test query (if Trino is available and the pool doesn't already use these credentials), and
	 * load and validate the data management configurations.
	 * Nothing is published and the Trino connection pool is not changed.
	 *
	 * @return The prepared reload.
	 * @throws HpcException If the system accounts or the data management configurations can't be
	 *                      loaded, a secret can't be read or is invalid, or the Trino test query
	 *                      fails.
	 */
	private PreparedReload prepareReload() throws HpcException {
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

		// Verify the Trino secret (it is applied to the Trino data source with the reload). Credentials
		// the pool already uses were verified when they were applied, so a reload that doesn't change
		// them (e.g. an unrelated system account write) doesn't depend on Trino being reachable.
		HpcIntegratedSystemAccount trinoCredentials = null;
		if (Boolean.FALSE.equals(trinoAvailable)) {
			logger.info("Trino is not available. Skipping Trino credentials and connection test");
		} else {
			trinoCredentials = secretsProxy.getSystemAccountCredentials(HpcIntegratedSystem.TRINO);
			if (!trinoConnectionDAO.usesCredentials(trinoCredentials.getUsername(), trinoCredentials.getPassword())) {
				trinoConnectionDAO.testConnection(trinoCredentials.getUsername(), trinoCredentials.getPassword());
			}
		}

		return new PreparedReload(
				new SystemAccounts(newSingularSystemAccounts, newSingularDataTransferAccounts,
						newMultiDataTransferAccounts),
				trinoCredentials, dataMgmtConfigLocator.prepare());
	}

	/**
	 * Apply a prepared reload: apply the verified Trino credentials to the Trino data source (a new
	 * connection pool is swapped in only if they changed), then publish the system accounts snapshot
	 * and the data management configurations. Can't fail.
	 *
	 * @param prepared The prepared reload.
	 */
	private void apply(PreparedReload prepared) {
		if (prepared.trinoCredentials != null) {
			trinoConnectionDAO.applyCredentials(prepared.trinoCredentials.getUsername(),
					prepared.trinoCredentials.getPassword());
		}
		synchronized (HpcDataManagementConfigurationLocator.PUBLICATION_LOCK) {
			systemAccounts = prepared.systemAccounts;
			dataMgmtConfigLocator.publish(prepared.configurations);
		}
		dataMgmtConfigLocator.logPublished(prepared.configurations);
	}


	/**
	 * Describe a failed transaction for a log line, without any exception message: the SQL state and
	 * error code of the driver exception when there is one, otherwise the exception class chain.
	 *
	 * @param e The transaction or data access exception.
	 * @return The description.
	 */
	private static String describe(NestedRuntimeException e) {
		final Throwable cause = e.getMostSpecificCause();
		return cause instanceof SQLException ? HpcSqlExceptionDiagnostics.describe((SQLException) cause)
				: HpcSqlExceptionDiagnostics.causeChain(e);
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

	/**
	 * Select which pool of Globus app accounts to use, based on the data management configuration's
	 * DOC (or the default classifier).
	 *
	 * @param accounts            The system accounts snapshot to select from.
	 * @param hpcDataMgmtConfigId The ID of specific data management configuration.
	 * @return The pool of Globus app accounts, or null if there is none for the classifier.
	 * @throws HpcException If the data management configuration can't be looked up.
	 */
	private List<PooledSystemAccountWrapper> accessProperPool(SystemAccounts accounts,
			HpcDataManagementConfigurationLocator.Configurations configurations, String hpcDataMgmtConfigId)
			throws HpcException {
		logger.info(
				String.format("accessProperPool: entered with received hpcDataMgmtConfigId = %s", hpcDataMgmtConfigId));
		String docClassifier = null;
		final Map<String, List<PooledSystemAccountWrapper>> classifier2PoolMap = accounts.multiDataTransferAccounts
				.get(HpcDataTransferType.GLOBUS);
		final HpcDataManagementConfiguration dmConfig = configurations.get(hpcDataMgmtConfigId);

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

	/**
	 * Get the least used Globus app account from the pool of the given data management
	 * configuration.
	 *
	 * @param accounts            The system accounts snapshot to select from.
	 * @param hpcDataMgmtConfigId The ID of specific data management configuration.
	 * @return The Globus app account.
	 * @throws HpcException If no account can be obtained from the pool.
	 */
	private HpcIntegratedSystemAccount obtainPooledGlobusAppAcctInfo(SystemAccounts accounts,
			HpcDataManagementConfigurationLocator.Configurations configurations,
			String hpcDataMgmtConfigId) throws HpcException {
		logger.info(String.format("obtainPooledGlobusAppAcctInfo: received hpcDataMgmtConfigId = %s.",
				hpcDataMgmtConfigId));
		final List<PooledSystemAccountWrapper> theGlobusAcctsPool = accessProperPool(accounts, configurations,
				hpcDataMgmtConfigId);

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
