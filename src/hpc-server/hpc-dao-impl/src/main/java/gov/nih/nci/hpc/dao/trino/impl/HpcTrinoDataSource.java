/**
 * HpcTrinoDataSource.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.trino.impl;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

import org.apache.commons.dbcp2.BasicDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.datasource.AbstractDataSource;

/**
 * HPC Trino Data Source.
 *
 * <p>Delegates to a Trino connection pool that uses the credentials from the secrets store. New
 * credentials are applied by swapping in a new pool (created lazily, so the swap can't fail) and
 * closing the previous one; connections already borrowed from it are closed when returned. Until
 * credentials are applied, connection requests fail.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcTrinoDataSource extends AbstractDataSource {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// The error message when a connection is requested before the credentials are applied.
	static final String CREDENTIALS_NOT_APPLIED_MESSAGE = "Trino credentials have not been applied";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The JDBC driver class name.
	private String driverClassName = null;

	// The JDBC URL.
	private String url = null;

	// The maximum number of active connections of each pool.
	private int maxTotal = 0;

	// The connection pool with the applied credentials (null until they are applied).
	private volatile BasicDataSource pool = null;

	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Constructor for Spring Dependency Injection. */
	public HpcTrinoDataSource() {
		super();
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	/**
	 * Get a connection from the current pool. If the pool is replaced (and closed) between reading it
	 * and borrowing from it, the connection is borrowed from the new pool, again as often as reloads
	 * replace the pool in the meantime.
	 *
	 * @return A connection.
	 * @throws SQLException If the credentials have not been applied, or the pool fails.
	 */
	@Override
	public Connection getConnection() throws SQLException {
		BasicDataSource current = pool;
		if (current == null) {
			throw new SQLException(CREDENTIALS_NOT_APPLIED_MESSAGE);
		}
		while (true) {
			try {
				return current.getConnection();
			} catch (SQLException e) {
				final BasicDataSource replacement = pool;
				if (replacement == current || !current.isClosed()) {
					throw e;
				}
				current = replacement;
			}
		}
	}

	/**
	 * Not supported: the pool uses the credentials from the secrets store.
	 *
	 * @param username The username.
	 * @param password The password.
	 * @return Never returns.
	 * @throws UnsupportedOperationException Always.
	 */
	@Override
	public Connection getConnection(String username, String password) {
		throw new UnsupportedOperationException("Not supported by the Trino data source");
	}

	/**
	 * Get the JDBC driver class name.
	 *
	 * @return The JDBC driver class name.
	 */
	public String getDriverClassName() {
		return driverClassName;
	}

	/**
	 * Set the JDBC driver class name.
	 *
	 * @param driverClassName The JDBC driver class name.
	 */
	public void setDriverClassName(String driverClassName) {
		this.driverClassName = driverClassName;
	}

	/**
	 * Get the JDBC URL.
	 *
	 * @return The JDBC URL.
	 */
	public String getUrl() {
		return url;
	}

	/**
	 * Set the JDBC URL.
	 *
	 * @param url The JDBC URL.
	 */
	public void setUrl(String url) {
		this.url = url;
	}

	/**
	 * Set the maximum number of active connections of each pool.
	 *
	 * @param maxTotal The maximum number of active connections.
	 */
	public void setMaxTotal(int maxTotal) {
		this.maxTotal = maxTotal;
	}

	/**
	 * Tell whether the current pool uses the given credentials.
	 *
	 * @param username The Trino username.
	 * @param password The Trino password.
	 * @return True if credentials were applied and they are the given ones.
	 */
	boolean usesCredentials(String username, String password) {
		final BasicDataSource current = pool;
		return current != null && Objects.equals(username, current.getUsername())
				&& Objects.equals(password, current.getPassword());
	}

	/**
	 * Replace the pool with a new pool that uses the given credentials, and close the previous pool.
	 * The new pool connects on first use, so this can't fail; a failure to close the previous pool is
	 * logged only.
	 *
	 * @param username The Trino username.
	 * @param password The Trino password.
	 */
	synchronized void replacePool(String username, String password) {
		final BasicDataSource newPool = createPool();
		newPool.setDriverClassName(driverClassName);
		newPool.setUrl(url);
		newPool.setMaxTotal(maxTotal);
		newPool.setUsername(username);
		newPool.setPassword(password);
		final BasicDataSource previous = pool;
		pool = newPool;
		closePool(previous);
	}

	/**
	 * Close the current pool (Spring destroy method).
	 */
	public synchronized void close() {
		closePool(pool);
	}

	/**
	 * Create an unconfigured pool (overridden in unit tests).
	 *
	 * @return A new pool.
	 */
	BasicDataSource createPool() {
		return new BasicDataSource();
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Close a pool, logging (without the driver message) a failure to close it.
	 *
	 * @param poolToClose The pool to close, or null.
	 */
	private void closePool(BasicDataSource poolToClose) {
		if (poolToClose == null) {
			return;
		}
		try {
			poolToClose.close();
		} catch (SQLException | RuntimeException e) {
			logger.warn("Failed to close a Trino DB connection pool ({})", e.getClass().getName());
		}
	}
}
