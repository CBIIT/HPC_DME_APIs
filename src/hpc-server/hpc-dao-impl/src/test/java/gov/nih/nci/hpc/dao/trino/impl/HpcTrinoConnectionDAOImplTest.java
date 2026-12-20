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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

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

	// The mocked Trino statement.
	@Mock
	private Statement statement = null;

	// The DAO under test.
	@InjectMocks
	private HpcTrinoConnectionDAOImpl trinoConnectionDAO = null;

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/**
	 * Connect sets the credentials, restarts the pool, then runs a bounded test query (the Trino
	 * driver connects lazily) and closes the statement and connection.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnect() throws Exception {
		when(dataSource.getConnection()).thenReturn(connection);
		when(connection.createStatement()).thenReturn(statement);

		trinoConnectionDAO.connect(USERNAME, PASSWORD);

		InOrder order = inOrder(dataSource, connection, statement);
		order.verify(dataSource).setUsername(USERNAME);
		order.verify(dataSource).setPassword(PASSWORD);
		order.verify(dataSource).restart();
		order.verify(dataSource).getConnection();
		order.verify(statement).setQueryTimeout(30);
		order.verify(statement).execute("SELECT 1");
		order.verify(statement).close();
		order.verify(connection).close();
	}

	/**
	 * Credentials rejected (or an unreachable endpoint) only detected by the test query, because the
	 * driver connects lazily, fail the connect and restore the previous credentials.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectTestQueryFailureRestoresPreviousCredentials() throws Exception {
		when(dataSource.getUsername()).thenReturn(USERNAME);
		when(dataSource.getPassword()).thenReturn(PASSWORD);
		when(dataSource.getConnection()).thenReturn(connection);
		when(connection.createStatement()).thenReturn(statement);
		when(statement.execute("SELECT 1")).thenThrow(new SQLException("Authentication failed"));

		HpcException e = assertThrows(HpcException.class,
				() -> trinoConnectionDAO.connect("rejected-user", "rejected-pass"));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		verify(connection).close();
		InOrder order = inOrder(dataSource);
		order.verify(dataSource).setUsername("rejected-user");
		order.verify(dataSource).setPassword("rejected-pass");
		order.verify(dataSource).restart();
		order.verify(dataSource).setUsername(USERNAME);
		order.verify(dataSource).setPassword(PASSWORD);
		order.verify(dataSource).restart();
	}

	/**
	 * A failed test connection is reported as a database error without the credentials, the driver
	 * message or the driver exception as its cause.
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
		assertNull(e.getCause());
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
