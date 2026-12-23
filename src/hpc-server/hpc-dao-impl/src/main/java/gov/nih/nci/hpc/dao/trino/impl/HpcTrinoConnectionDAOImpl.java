/**
 * HpcTrinoConnectionDAOImpl.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.trino.impl;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

import gov.nih.nci.hpc.dao.HpcTrinoConnectionDAO;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.util.HpcSqlExceptionDiagnostics;

/**
 * HPC Trino Connection DAO Implementation.
 *
 * <p>Verifies the Trino credentials (read from the secrets store) with a test query on a separate
 * connection, and applies verified credentials to the Trino (VAST catalog) data source by swapping in
 * a new connection pool. The pool is not replaced when the credentials are unchanged.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcTrinoConnectionDAOImpl implements HpcTrinoConnectionDAO {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// SQL Queries.
	// The Trino JDBC driver connects lazily, so a query is needed to verify the endpoint and credentials.
	private static final String TEST_QUERY_SQL = "SELECT 1";

	// The test query timeout (seconds).
	private static final int TEST_QUERY_TIMEOUT_SECONDS = 30;

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The Trino data source (connection pool).
	@Autowired
	@Qualifier("hpcTrinoDataSource")
	private HpcTrinoDataSource dataSource = null;

	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Constructor for Spring Dependency Injection. */
	HpcTrinoConnectionDAOImpl() {}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	// ---------------------------------------------------------------------//
	// HpcTrinoConnectionDAO Interface Implementation
	// ---------------------------------------------------------------------//

	@Override
	public void testConnection(String username, String password) throws HpcException {
		// A separate connection, so queries that concurrently borrow from the pool keep using the
		// current credentials.
		try (Connection connection = openTestConnection(username, password);
				Statement statement = connection.createStatement()) {
			statement.setQueryTimeout(TEST_QUERY_TIMEOUT_SECONDS);
			statement.execute(TEST_QUERY_SQL);
		} catch (SQLException | RuntimeException e) {
			String diagnostics = e instanceof SQLException
					? HpcSqlExceptionDiagnostics.describe((SQLException) e)
					: HpcSqlExceptionDiagnostics.causeChain(e);
			logger.error("Trino DB test connection failed ({})", diagnostics);
			// The driver exception is not included, so a credential value can't leak into the error.
			throw new HpcException("Failed to connect to Trino DB. Check the Trino secret and connection config",
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.VAST);
		}
	}

	@Override
	public boolean usesCredentials(String username, String password) {
		return dataSource.usesCredentials(username, password);
	}

	@Override
	public synchronized void applyCredentials(String username, String password) {
		if (dataSource.usesCredentials(username, password)) {
			// Replacing the pool would discard its connections and interrupt concurrent Trino queries.
			logger.info("Trino DB credentials unchanged, the connection pool is not replaced");
			return;
		}
		dataSource.replacePool(username, password);
		logger.info("Applied the Trino DB credentials to a new connection pool for {}", dataSource.getUrl());
	}

	// ---------------------------------------------------------------------//
	// Package Methods
	// ---------------------------------------------------------------------//

	/**
	 * Open a connection to the pool's URL with the given credentials, outside the pool. The driver
	 * registered with the DriverManager is reused, since each Trino driver instance holds its own HTTP
	 * client resources.
	 *
	 * @param username The Trino user name.
	 * @param password The Trino password.
	 * @return A new connection, not managed by the pool. The caller closes it.
	 * @throws SQLException If the driver can't be loaded or the connection fails.
	 */
	Connection openTestConnection(String username, String password) throws SQLException {
		try {
			// Loading the driver class registers the driver with the DriverManager.
			Class.forName(dataSource.getDriverClassName());

		} catch (ClassNotFoundException e) {
			throw new SQLException("Failed to load the Trino JDBC driver");
		}
		final Driver driver = DriverManager.getDriver(dataSource.getUrl());
		Properties properties = new Properties();
		properties.setProperty("user", username);
		properties.setProperty("password", password);
		Connection connection = driver.connect(dataSource.getUrl(), properties);
		if (connection == null) {
			throw new SQLException("The Trino JDBC driver does not accept the configured URL");
		}
		return connection;
	}
}
