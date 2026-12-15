/**
 * HpcTrinoConnectionDAOImplTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.trino.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;

import org.apache.commons.dbcp2.BasicDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * Unit tests for {@link HpcTrinoConnectionDAOImpl}.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
@ExtendWith(MockitoExtension.class)
public class HpcTrinoConnectionDAOImplTest {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// Fake credentials used in the tests.
	private static final String USERNAME = "test-user";
	private static final String PASSWORD = "test-pass";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The mocked Trino data source.
	@Mock
	private BasicDataSource dataSource = null;

	// The mocked Trino connection.
	@Mock
	private Connection connection = null;

	// The DAO under test.
	@InjectMocks
	private HpcTrinoConnectionDAOImpl trinoConnectionDAO = null;

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/**
	 * Connect sets the credentials, restarts the pool, then opens and closes one test connection.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnect() throws Exception {
		when(dataSource.getConnection()).thenReturn(connection);

		trinoConnectionDAO.connect(USERNAME, PASSWORD);

		InOrder order = inOrder(dataSource, connection);
		order.verify(dataSource).setUsername(USERNAME);
		order.verify(dataSource).setPassword(PASSWORD);
		order.verify(dataSource).restart();
		order.verify(dataSource).getConnection();
		order.verify(connection).close();
	}

	/**
	 * A failed test connection is reported as a database error without the credentials or the
	 * driver message.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectFailure() throws Exception {
		when(dataSource.getConnection())
				.thenThrow(new SQLException("Authentication failed for " + USERNAME + "/" + PASSWORD));

		HpcException e = assertThrows(HpcException.class, () -> trinoConnectionDAO.connect(USERNAME, PASSWORD));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		assertFalse(e.getMessage().contains(USERNAME));
		assertFalse(e.getMessage().contains(PASSWORD));
		verify(dataSource, times(1)).restart();
	}

	/**
	 * After a successful connect, a failed connect with rejected credentials (e.g. a runtime reload
	 * after a bad rotation) restores the previous credentials and restarts the pool.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectFailureRestoresPreviousCredentials() throws Exception {
		when(dataSource.getUsername()).thenReturn(USERNAME);
		when(dataSource.getPassword()).thenReturn(PASSWORD);
		when(dataSource.getConnection()).thenThrow(new SQLException("Authentication failed"));

		assertThrows(HpcException.class, () -> trinoConnectionDAO.connect("rejected-user", "rejected-pass"));

		InOrder order = inOrder(dataSource);
		order.verify(dataSource).setUsername("rejected-user");
		order.verify(dataSource).setPassword("rejected-pass");
		order.verify(dataSource).restart();
		order.verify(dataSource).getConnection();
		order.verify(dataSource).setUsername(USERNAME);
		order.verify(dataSource).setPassword(PASSWORD);
		order.verify(dataSource).restart();
	}
}
