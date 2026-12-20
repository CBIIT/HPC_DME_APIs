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
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

import org.apache.commons.dbcp2.BasicDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

import gov.nih.nci.hpc.dao.HpcTrinoConnectionDAO;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * HPC Trino Connection DAO Implementation.
 *
 * <p>Verifies the Trino credentials (read from the secrets store) with a test query on a separate
 * connection, then applies them to the Trino (VAST catalog) connection pool. The pool never uses
 * credentials that failed the test query.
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
	private BasicDataSource dataSource = null;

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
	public void connect(String username, String password) throws HpcException {
		synchronized (dataSource) {
			// Test the new credentials on a separate connection, so queries that concurrently borrow
			// from the pool keep using the current credentials until the new ones are verified.
			try (Connection connection = openTestConnection(username, password);
					Statement statement = connection.createStatement()) {
				statement.setQueryTimeout(TEST_QUERY_TIMEOUT_SECONDS);
				statement.execute(TEST_QUERY_SQL);

			} catch (SQLException e) {
				logger.error("Trino DB test connection failed (SQL state: {}, error code: {})", e.getSQLState(),
						e.getErrorCode());
				// The driver exception is not included, so a credential value can't leak into the error.
				throw new HpcException("Failed to connect to Trino DB. Check the Trino secret and connection config",
						HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.VAST);
			}

			final String previousUsername = dataSource.getUsername();
			final String previousPassword = dataSource.getPassword();
			dataSource.setUsername(username);
			dataSource.setPassword(password);
			try {
				dataSource.restart();
				logger.info("Connected to Trino DB at {}", dataSource.getUrl());

			} catch (SQLException e) {
				restorePreviousCredentials(previousUsername, previousPassword);
				logger.error("Trino DB pool restart failed (SQL state: {}, error code: {})", e.getSQLState(),
						e.getErrorCode());
				throw new HpcException("Failed to restart the Trino DB connection pool",
						HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.VAST);
			}
		}
	}

	// ---------------------------------------------------------------------//
	// Package Methods
	// ---------------------------------------------------------------------//

	/**
	 * Open a connection to the pool's URL with the given credentials, outside the pool.
	 *
	 * @param username The Trino user name.
	 * @param password The Trino password.
	 * @return A new connection, not managed by the pool. The caller closes it.
	 * @throws SQLException If the driver can't be loaded or the connection fails.
	 */
	Connection openTestConnection(String username, String password) throws SQLException {
		final Driver driver;
		try {
			driver = (Driver) Class.forName(dataSource.getDriverClassName()).getDeclaredConstructor().newInstance();

		} catch (ReflectiveOperationException | ClassCastException e) {
			throw new SQLException("Failed to load the Trino JDBC driver");
		}
		Properties properties = new Properties();
		properties.setProperty("user", username);
		properties.setProperty("password", password);
		Connection connection = driver.connect(dataSource.getUrl(), properties);
		if (connection == null) {
			throw new SQLException("The Trino JDBC driver does not accept the configured URL");
		}
		return connection;
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Restore the credentials the pool used before a failed pool restart, so subsequent Trino queries
	 * keep working. Nothing is restored if the pool had no credentials (i.e. the failure is at
	 * startup). Must be called while holding the data source lock.
	 *
	 * @param previousUsername The user name the pool used before the failed restart.
	 * @param previousPassword The password the pool used before the failed restart.
	 */
	private void restorePreviousCredentials(String previousUsername, String previousPassword) {
		if (previousUsername == null) {
			return;
		}
		dataSource.setUsername(previousUsername);
		dataSource.setPassword(previousPassword);
		try {
			dataSource.restart();
			logger.warn("Restored the previous Trino DB credentials after a failed pool restart");

		} catch (SQLException e) {
			logger.error("Failed to restart the Trino DB pool with the previous credentials");
		}
	}
}
