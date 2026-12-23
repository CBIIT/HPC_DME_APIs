/**
 * HpcOracleDataSource.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.oracle.impl;

import java.sql.Connection;
import java.sql.SQLException;

import org.apache.commons.dbcp2.BasicDataSource;

/**
 * HPC Oracle Data Source (connection pool).
 *
 * <p>The credentials are read from the secrets store at startup. The DAO first validates them with
 * a bounded direct-driver test connection, then applies them here to open the pool. Until that
 * succeeds, no pooled connection is handed out.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcOracleDataSource extends BasicDataSource {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// The error message when a connection is requested before the credentials are applied.
	static final String CREDENTIALS_NOT_APPLIED_MESSAGE = "Oracle credentials have not been applied";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// Indicator whether the credentials have been applied.
	private volatile boolean credentialsApplied = false;

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Constructor for Spring Dependency Injection. */
	public HpcOracleDataSource() {
		super();
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	/**
	 * Get a connection from the pool.
	 *
	 * @return A connection.
	 * @throws SQLException If the credentials have not been applied, or the pool fails.
	 */
	@Override
	public Connection getConnection() throws SQLException {
		assertCredentialsApplied();
		return super.getConnection();
	}

	/**
	 * Not supported by the pool (as in {@link BasicDataSource}); fails the same way before the
	 * credentials are applied.
	 *
	 * @param username The username.
	 * @param password The password.
	 * @return Never returns.
	 * @throws SQLException If the credentials have not been applied.
	 * @throws UnsupportedOperationException Always, once the credentials are applied.
	 */
	@Override
	public Connection getConnection(String username, String password) throws SQLException {
		assertCredentialsApplied();
		return super.getConnection(username, password);
	}

	/**
	 * Set the credentials of the pool and open it to connection requests after the DAO's direct
	 * connection test succeeds.
	 *
	 * @param username The Oracle username.
	 * @param password The Oracle password.
	 */
	void applyCredentials(String username, String password) {
		setUsername(username);
		setPassword(password);
		credentialsApplied = true;
	}

	/**
	 * Close the pool to connection requests (used when the test connection with the applied
	 * credentials fails).
	 */
	void revokeCredentials() {
		credentialsApplied = false;
		setUsername(null);
		setPassword(null);
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Check that the credentials have been applied.
	 *
	 * @throws SQLException If the credentials have not been applied.
	 */
	private void assertCredentialsApplied() throws SQLException {
		if (!credentialsApplied) {
			throw new SQLException(CREDENTIALS_NOT_APPLIED_MESSAGE);
		}
	}
}
