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
import java.sql.SQLException;
import java.sql.Statement;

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
 * <p>Applies the Trino credentials (read from the secrets store) to the Trino (VAST catalog)
 * connection pool and verifies them with a test query.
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
			final String previousUsername = dataSource.getUsername();
			final String previousPassword = dataSource.getPassword();
			try {
				dataSource.setUsername(username);
				dataSource.setPassword(password);
				dataSource.restart();
				try (Connection connection = dataSource.getConnection();
						Statement statement = connection.createStatement()) {
					statement.setQueryTimeout(TEST_QUERY_TIMEOUT_SECONDS);
					statement.execute(TEST_QUERY_SQL);
					logger.info("Connected to Trino DB at {}", dataSource.getUrl());
				}

			} catch (SQLException e) {
				restorePreviousCredentials(previousUsername, previousPassword);
				logger.error("Trino DB test connection failed (SQL state: {}, error code: {})", e.getSQLState(),
						e.getErrorCode());
				// The driver exception is not included, so a credential value can't leak into the error.
				throw new HpcException("Failed to connect to Trino DB. Check the Trino secret and connection config",
						HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.VAST);
			}
		}
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Restore the credentials the pool used before a failed connect, so a rejected secret on a
	 * runtime reload doesn't break subsequent Trino queries. Nothing is restored if the pool had no
	 * credentials (i.e. the failure is at startup). Must be called while holding the data source lock.
	 *
	 * @param previousUsername The user name the pool used before the failed connect.
	 * @param previousPassword The password the pool used before the failed connect.
	 */
	private void restorePreviousCredentials(String previousUsername, String previousPassword) {
		if (previousUsername == null) {
			return;
		}
		dataSource.setUsername(previousUsername);
		dataSource.setPassword(previousPassword);
		try {
			dataSource.restart();
			logger.warn("Restored the previous Trino DB credentials after a failed connect");

		} catch (SQLException e) {
			logger.error("Failed to restart the Trino DB pool with the previous credentials");
		}
	}
}
