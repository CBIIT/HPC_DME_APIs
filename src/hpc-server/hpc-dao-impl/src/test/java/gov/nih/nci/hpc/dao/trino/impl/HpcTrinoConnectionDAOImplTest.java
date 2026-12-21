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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import org.apache.commons.dbcp2.BasicDataSource;
import org.junit.jupiter.api.BeforeEach;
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

	// The mocked Trino test connection.
	@Mock
	private Connection connection = null;

	// The mocked Trino statement.
	@Mock
	private Statement statement = null;

	// The DAO under test (spied, to stub the test connection).
	@InjectMocks
	private HpcTrinoConnectionDAOImpl trinoConnectionDAO = null;

	// ---------------------------------------------------------------------//
	// Test Setup
	// ---------------------------------------------------------------------//

	/** Spy the DAO, so the tests control the separate test connection. */
	@BeforeEach
	public void setUp() {
		trinoConnectionDAO = spy(trinoConnectionDAO);
	}

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/**
	 * Connect runs a bounded test query on a separate connection (the Trino driver connects lazily),
	 * closes it, and only then sets the pool credentials and restarts the pool.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnect() throws Exception {
		doReturn(connection).when(trinoConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		when(connection.createStatement()).thenReturn(statement);

		trinoConnectionDAO.connect(USERNAME, PASSWORD);

		InOrder order = inOrder(trinoConnectionDAO, statement, connection, dataSource);
		order.verify(trinoConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		order.verify(statement).setQueryTimeout(30);
		order.verify(statement).execute("SELECT 1");
		order.verify(statement).close();
		order.verify(connection).close();
		order.verify(dataSource).setUsername(USERNAME);
		order.verify(dataSource).setPassword(PASSWORD);
		order.verify(dataSource).restart();
		verify(dataSource, never()).getConnection();
	}

	/**
	 * An open pool that already uses the same credentials is not restarted, so concurrent Trino
	 * queries are not interrupted. The credentials are still verified with the test query.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectUnchangedCredentialsSkipsRestart() throws Exception {
		doReturn(connection).when(trinoConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		when(connection.createStatement()).thenReturn(statement);
		when(dataSource.getUsername()).thenReturn(USERNAME);
		when(dataSource.getPassword()).thenReturn(PASSWORD);
		when(dataSource.isClosed()).thenReturn(false);

		trinoConnectionDAO.connect(USERNAME, PASSWORD);

		verify(statement).execute("SELECT 1");
		verify(dataSource, never()).setUsername(anyString());
		verify(dataSource, never()).setPassword(anyString());
		verify(dataSource, never()).restart();
	}

	/**
	 * A closed pool is restarted even when the credentials are unchanged.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectClosedPoolRestarts() throws Exception {
		doReturn(connection).when(trinoConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		when(connection.createStatement()).thenReturn(statement);
		when(dataSource.getUsername()).thenReturn(USERNAME);
		when(dataSource.getPassword()).thenReturn(PASSWORD);
		when(dataSource.isClosed()).thenReturn(true);

		trinoConnectionDAO.connect(USERNAME, PASSWORD);

		verify(dataSource).restart();
	}

	/**
	 * Credentials rejected by the test query (the driver connects lazily) fail the connect and are
	 * never applied to the pool, so concurrent pool users keep the current credentials.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectTestQueryFailureLeavesPoolUnchanged() throws Exception {
		doReturn(connection).when(trinoConnectionDAO).openTestConnection("rejected-user", "rejected-pass");
		when(connection.createStatement()).thenReturn(statement);
		when(statement.execute("SELECT 1")).thenThrow(new SQLException("Authentication failed"));

		HpcException e = assertThrows(HpcException.class,
				() -> trinoConnectionDAO.connect("rejected-user", "rejected-pass"));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		verify(connection).close();
		verify(dataSource, never()).setUsername(anyString());
		verify(dataSource, never()).setPassword(anyString());
		verify(dataSource, never()).restart();
	}

	/**
	 * A failed test connection is reported as a database error without the credentials, the driver
	 * message or the driver exception as its cause, and the pool is untouched.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectFailure() throws Exception {
		doThrow(new SQLException("Authentication failed for " + USERNAME + "/" + PASSWORD)).when(trinoConnectionDAO)
				.openTestConnection(USERNAME, PASSWORD);

		HpcException e = assertThrows(HpcException.class, () -> trinoConnectionDAO.connect(USERNAME, PASSWORD));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		assertFalse(e.getMessage().contains(USERNAME));
		assertFalse(e.getMessage().contains(PASSWORD));
		assertNull(e.getCause());
		verify(dataSource, never()).restart();
	}

	/**
	 * If the pool restart fails after the new credentials passed the test query, the previous
	 * credentials are restored and the pool is restarted with them.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testPoolRestartFailureRestoresPreviousCredentials() throws Exception {
		doReturn(connection).when(trinoConnectionDAO).openTestConnection("new-user", "new-pass");
		when(connection.createStatement()).thenReturn(statement);
		when(dataSource.getUsername()).thenReturn(USERNAME);
		when(dataSource.getPassword()).thenReturn(PASSWORD);
		doThrow(new SQLException("restart failed")).doNothing().when(dataSource).restart();

		HpcException e = assertThrows(HpcException.class, () -> trinoConnectionDAO.connect("new-user", "new-pass"));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		assertNull(e.getCause());
		InOrder order = inOrder(dataSource);
		order.verify(dataSource).setUsername("new-user");
		order.verify(dataSource).setPassword("new-pass");
		order.verify(dataSource).restart();
		order.verify(dataSource).setUsername(USERNAME);
		order.verify(dataSource).setPassword(PASSWORD);
		order.verify(dataSource).restart();
	}

	/**
	 * The test connection uses the pool's registered driver and URL, outside the pool.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testOpenTestConnectionRejectsUnsupportedUrl() throws Exception {
		when(dataSource.getDriverClassName()).thenReturn("io.trino.jdbc.TrinoDriver");
		when(dataSource.getUrl()).thenReturn("jdbc:not-trino://localhost");

		assertThrows(SQLException.class, () -> trinoConnectionDAO.openTestConnection(USERNAME, PASSWORD));

		verify(dataSource, never()).getConnection();
	}

	/**
	 * The failure log names the cause chain's exception classes, without messages, and stops at the
	 * depth limit, which also bounds a cyclic chain.
	 */
	@Test
	public void testCauseChain() {
		SQLException e = new SQLException("secret-password rejected",
				new java.io.IOException("io", new javax.net.ssl.SSLHandshakeException("tls")));
		assertEquals("java.sql.SQLException < java.io.IOException < javax.net.ssl.SSLHandshakeException",
				HpcTrinoConnectionDAOImpl.causeChain(e));
		assertFalse(HpcTrinoConnectionDAOImpl.causeChain(e).contains("secret-password"));

		Throwable deep = new SQLException("bottom");
		for (int i = 0; i < 20; i++) {
			deep = new SQLException("level", deep);
		}
		assertEquals(11, HpcTrinoConnectionDAOImpl.causeChain(deep).split(" < ").length);

		SQLException a = new SQLException("a");
		SQLException b = new SQLException("b", a);
		a.initCause(b);
		assertEquals(11, HpcTrinoConnectionDAOImpl.causeChain(a).split(" < ").length);
	}
}
