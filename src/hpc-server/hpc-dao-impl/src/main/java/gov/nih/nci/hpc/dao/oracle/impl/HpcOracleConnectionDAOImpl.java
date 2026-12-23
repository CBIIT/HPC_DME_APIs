/**
 * HpcOracleConnectionDAOImpl.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.oracle.impl;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.Properties;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

import gov.nih.nci.hpc.dao.HpcOracleConnectionDAO;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.util.HpcSqlExceptionDiagnostics;

/**
 * HPC Oracle Connection DAO Implementation.
 *
 * <p>Applies the Oracle encryption key and credentials (read from the secrets store) to the Oracle
 * encryptor and connection pool, and verifies the credentials with a test connection.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcOracleConnectionDAOImpl implements HpcOracleConnectionDAO {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// The test connection timeout (seconds): bounds opening and validating the test connection.
	private static final int TEST_CONNECTION_TIMEOUT_SECONDS = 30;

	// The Oracle Net connect and handshake timeout (milliseconds).
	private static final int TEST_CONNECT_TIMEOUT_MILLIS = 30000;

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The Oracle data source (connection pool).
	@Autowired
	@Qualifier("hpcOracleDataSource")
	private HpcOracleDataSource dataSource = null;

	// The Oracle encryptor.
	@Autowired
	@Qualifier("hpcOracleEncryptor")
	private HpcEncryptor encryptor = null;

	// The test connection timeout (seconds); TEST_CONNECTION_TIMEOUT_SECONDS except in unit tests.
	int testConnectionTimeoutSeconds = TEST_CONNECTION_TIMEOUT_SECONDS;

	// Indicator whether connect() was called.
	private boolean connectCalled = false;

	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Constructor for Spring Dependency Injection. */
	HpcOracleConnectionDAOImpl() {}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	// ---------------------------------------------------------------------//
	// HpcOracleConnectionDAO Interface Implementation
	// ---------------------------------------------------------------------//

	@Override
	public synchronized void connect(String username, String password, String encryptionKey)
			throws HpcException {
		validateNotEmpty(username, "username");
		validateNotEmpty(password, "password");
		validateNotEmpty(encryptionKey, "encryption key");
		if (connectCalled) {
			throw new HpcException(
					"connect() was already called (a previous attempt succeeded or failed); restart the application",
					HpcErrorType.UNEXPECTED_ERROR);
		}
		connectCalled = true;

		// Validates the key before the DB is touched.
		encryptor.setKey(encryptionKey);
		boolean connected = false;
		try {
			testConnection(username, password);
			dataSource.applyCredentials(username, password);
			connected = true;
			logger.info("Connected to Oracle DB at {}", dataSource.getUrl());

		} catch (SQLException e) {
			logger.error("Oracle DB test connection failed ({})", HpcSqlExceptionDiagnostics.describe(e));
			// The driver exception is not included, so a credential value can't leak into the error.
			throw new HpcException("Failed to connect to the Oracle DB with the credentials from the secrets store",
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE);

		} catch (RuntimeException e) {
			logger.error("Oracle DB test connection failed ({})", HpcSqlExceptionDiagnostics.causeChain(e));
			throw new HpcException("Failed to connect to the Oracle DB with the credentials from the secrets store",
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE);

		} finally {
			if (!connected) {
				// Fail closed: no connections and no encryption until a restart applies valid values.
				dataSource.revokeCredentials();
				encryptor.clearKey();
			}
		}
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Open and validate a test connection, bounded by the test connection timeout. The pool's
	 * getConnection() has no timeout of its own (the driver may wait for an unreachable host), so the
	 * test runs on a daemon thread; on timeout it's interrupted and abandoned, and connect() fails
	 * closed, so a connection it may still open is never handed out.
	 *
	 * @param username The Oracle user name.
	 * @param password The Oracle password.
	 * @throws SQLException  If the test connection can't be opened or is invalid.
	 * @throws HpcException  If the test connection times out or the wait is interrupted
	 *                       (DATABASE_ERROR).
	 */
	private void testConnection(String username, String password) throws SQLException, HpcException {
		final int timeoutSeconds = testConnectionTimeoutSeconds;
		final FutureTask<Void> test = new FutureTask<>(() -> {
			try (Connection connection = openTestConnection(username, password)) {
				if (!connection.isValid(timeoutSeconds)) {
					throw new SQLException("Invalid test connection");
				}
			}
			return null;
		});
		final Thread thread = new Thread(test, "hpc-oracle-test-connection");
		thread.setDaemon(true);
		thread.start();

		try {
			test.get(timeoutSeconds, TimeUnit.SECONDS);

		} catch (TimeoutException e) {
			test.cancel(true);
			logger.error("Oracle DB test connection timed out after {} seconds", timeoutSeconds);
			throw new HpcException("Timed out after " + timeoutSeconds
					+ " seconds connecting to the Oracle DB with the credentials from the secrets store",
					HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE);

		} catch (InterruptedException e) {
			test.cancel(true);
			Thread.currentThread().interrupt();
			throw new HpcException("Interrupted while connecting to the Oracle DB", HpcErrorType.DATABASE_ERROR,
					HpcIntegratedSystem.ORACLE);

		} catch (ExecutionException e) {
			final Throwable cause = e.getCause();
			if (cause instanceof SQLException) {
				throw (SQLException) cause;
			}
			if (cause instanceof RuntimeException) {
				throw (RuntimeException) cause;
			}
			if (cause instanceof Error) {
				throw (Error) cause;
			}
			// Not reached: the test throws only SQLException or unchecked exceptions.
			throw new IllegalStateException("Unexpected Oracle DB test connection failure: "
					+ cause.getClass().getName());
		}
	}

	/**
	 * Open the startup validation connection directly through the registered Oracle driver, without
	 * initializing the Spring-owned connection pool. A driver blocked during startup therefore
	 * cannot retain the pool's initialization lock or make Spring's context destruction wait for it.
	 *
	 * @param username The Oracle user name.
	 * @param password The Oracle password.
	 * @return The test connection, closed by the caller.
	 * @throws SQLException If the driver can't be loaded or the connection can't be opened.
	 */
	Connection openTestConnection(String username, String password) throws SQLException {
		try {
			Class.forName(dataSource.getDriverClassName());
		} catch (ClassNotFoundException e) {
			throw new SQLException("Failed to load the Oracle JDBC driver");
		}
		final String url = dataSource.getUrl();
		final Driver driver = DriverManager.getDriver(url);
		final Properties properties = new Properties();
		properties.setProperty("user", username);
		properties.setProperty("password", password);
		properties.setProperty("oracle.net.CONNECT_TIMEOUT", String.valueOf(TEST_CONNECT_TIMEOUT_MILLIS));
		properties.setProperty("oracle.net.OUTBOUND_CONNECT_TIMEOUT", String.valueOf(TEST_CONNECT_TIMEOUT_MILLIS));
		final Connection connection = driver.connect(url, properties);
		if (connection == null) {
			throw new SQLException("The Oracle JDBC driver does not accept the configured URL");
		}
		return connection;
	}

	/**
	 * Validate that an argument is not empty.
	 *
	 * @param value The argument value.
	 * @param name  The argument name (used in the error message; the value never is).
	 * @throws HpcException (INVALID_REQUEST_INPUT) If the value is null or empty.
	 */
	private static void validateNotEmpty(String value, String name) throws HpcException {
		if (StringUtils.isEmpty(value)) {
			throw new HpcException("Empty Oracle " + name, HpcErrorType.INVALID_REQUEST_INPUT);
		}
	}
}
