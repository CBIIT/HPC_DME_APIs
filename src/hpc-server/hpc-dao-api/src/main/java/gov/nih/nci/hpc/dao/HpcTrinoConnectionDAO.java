/**
 * HpcTrinoConnectionDAO.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao;

import gov.nih.nci.hpc.exception.HpcException;

/**
 * HPC Trino Connection DAO Interface.
 *
 * <p>Verifies the Trino (VAST catalog) credentials and applies them to the Trino connection pool.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public interface HpcTrinoConnectionDAO {
	/**
	 * Verify the credentials with a test query on a separate connection (the Trino driver connects
	 * lazily, so only a query verifies the endpoint and credentials). The connection pool is not
	 * changed.
	 *
	 * @param username The Trino username.
	 * @param password The Trino password.
	 * @throws HpcException If the test query fails (e.g. Trino is unreachable or rejects the
	 *                      credentials).
	 */
	public void testConnection(String username, String password) throws HpcException;

	/**
	 * Tell whether the connection pool already uses the given credentials. Such credentials were
	 * verified with testConnection when they were applied, so a reload that reads them again doesn't
	 * need to query Trino.
	 *
	 * @param username The Trino username.
	 * @param password The Trino password.
	 * @return True if credentials were applied and they are the given ones.
	 */
	public boolean usesCredentials(String username, String password);

	/**
	 * Apply verified credentials to the Trino connection pool: replace the pool with a new pool that
	 * uses them (it connects on first use) and close the previous pool; connections borrowed from it
	 * are closed when returned. Nothing changes if the pool already uses the same credentials, so
	 * concurrent Trino queries are not interrupted. Can't fail.
	 *
	 * @param username The Trino username (verified with testConnection).
	 * @param password The Trino password (verified with testConnection).
	 */
	public void applyCredentials(String username, String password);
}
