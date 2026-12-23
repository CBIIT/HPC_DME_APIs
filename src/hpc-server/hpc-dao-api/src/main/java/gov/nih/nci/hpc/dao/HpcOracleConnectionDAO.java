/**
 * HpcOracleConnectionDAO.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao;

import gov.nih.nci.hpc.exception.HpcException;

/**
 * HPC Oracle Connection DAO Interface.
 *
 * <p>Applies the Oracle encryption key and credentials (read from the secrets store) after a
 * bounded direct-driver connection test succeeds, then opens the Oracle connection pool.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public interface HpcOracleConnectionDAO {
	/**
	 * Set the Oracle encryption key, open and validate a direct-driver test connection outside the
	 * pool (bounded by a timeout), then apply the credentials to the pool. Called at startup before
	 * any Oracle DB access. Until it succeeds, the pool hands out no connections; on a connection
	 * failure, credentials are revoked and the key is cleared. An empty-argument rejection happens
	 * before the one-time attempt is consumed and may be retried; after non-empty arguments pass
	 * validation, a second call is rejected even if key or connection validation failed, and a
	 * restart is required.
	 *
	 * @param username      The Oracle username.
	 * @param password      The Oracle password.
	 * @param encryptionKey The Oracle encryption key (AES; 16, 24 or 32 bytes).
	 * @throws HpcException If an argument is empty (INVALID_REQUEST_INPUT), it was already called
	 *                      after a prior non-empty attempt (UNEXPECTED_ERROR), the key is rejected
	 *                      (SPRING_CONFIGURATION_ERROR), or the test connection fails or times out
	 *                      (DATABASE_ERROR).
	 */
	public void connect(String username, String password, String encryptionKey) throws HpcException;
}
