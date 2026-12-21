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
import java.util.Objects;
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
 * credentials that failed the test query, and an open pool is not restarted when the credentials
 * are unchanged.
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

	// The maximum number of exception causes named in a failure log.
	private static final int MAX_CAUSE_DEPTH = 10;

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
				logger.error("Trino DB test connection failed (SQL state: {}, error code: {}, causes: {})",
						e.getSQLState(), e.getErrorCode(), causeChain(e));
				// The driver exception is not included, so a credential value can't leak into the error.
				throw new HpcException("Failed to connect to Trino DB. Check the Trino secret and connection config",
						HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.VAST);
			}

			final String previousUsername = dataSource.getUsername();
			final String previousPassword = dataSource.getPassword();
			if (!dataSource.isClosed() && Objects.equals(username, previousUsername)
					&& Objects.equals(password, previousPassword)) {
				// A restart would discard the pool and interrupt concurrent Trino queries.
				logger.info("Trino DB credentials unchanged, the connection pool is not restarted");
				return;
			}

			dataSource.setUsername(username);
			dataSource.setPassword(password);
			try {
				dataSource.restart();
				logger.info("Connected to Trino DB at {}", dataSource.getUrl());

			} catch (SQLException e) {
				restorePreviousCredentials(previousUsername, previousPassword);
				logger.error("Trino DB pool restart failed (SQL state: {}, error code: {}, causes: {})",
						e.getSQLState(), e.getErrorCode(), causeChain(e));
				throw new HpcException("Failed to restart the Trino DB connection pool",
						HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.VAST);
			}
		}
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

	/**
	 * Name the exception classes in a cause chain, e.g. to tell a network or TLS failure from a
	 * rejected credential. Exception messages are left out, since a driver message may contain a
	 * credential value. At most MAX_CAUSE_DEPTH causes are named, which also bounds a cyclic chain
	 * (a cause that is its own cause ends the chain at once).
	 *
	 * @param e The exception.
	 * @return The class names, e.g. "java.sql.SQLException &lt; java.io.IOException".
	 */
	static String causeChain(Throwable e) {
		StringBuilder chain = new StringBuilder(e.getClass().getName());
		Throwable cause = e.getCause();
		for (int depth = 0; cause != null && cause != e && depth < MAX_CAUSE_DEPTH; depth++) {
			chain.append(" < ").append(cause.getClass().getName());
			e = cause;
			cause = cause.getCause();
		}
		return chain.toString();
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
