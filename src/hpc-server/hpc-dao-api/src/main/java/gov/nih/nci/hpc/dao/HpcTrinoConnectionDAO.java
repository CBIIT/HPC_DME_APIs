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
 * <p>Applies the Trino (VAST catalog) credentials to the Trino connection pool.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public interface HpcTrinoConnectionDAO {
	/**
	 * Set the credentials of the Trino connection pool, restart the pool and test a connection. On
	 * failure, the pool is restored to the credentials it used before the call (if any).
	 *
	 * @param username The Trino username.
	 * @param password The Trino password.
	 * @throws HpcException If the pool can't be restarted or a connection can't be opened.
	 */
	public void connect(String username, String password) throws HpcException;
}
