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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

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
	private HpcTrinoDataSource dataSource = null;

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
	 * The test runs a bounded test query on a separate connection (the Trino driver connects lazily)
	 * and closes it, without touching the data source.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testTestConnection() throws Exception {
		doReturn(connection).when(trinoConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		when(connection.createStatement()).thenReturn(statement);

		trinoConnectionDAO.testConnection(USERNAME, PASSWORD);

		InOrder order = inOrder(trinoConnectionDAO, statement, connection);
		order.verify(trinoConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		order.verify(statement).setQueryTimeout(30);
		order.verify(statement).execute("SELECT 1");
		order.verify(statement).close();
		order.verify(connection).close();
		verifyNoInteractions(dataSource);
	}

	/**
	 * Credentials rejected by the test query (the driver connects lazily) fail the test, and the
	 * data source is not touched.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testTestConnectionQueryFailure() throws Exception {
		doReturn(connection).when(trinoConnectionDAO).openTestConnection("rejected-user", "rejected-pass");
		when(connection.createStatement()).thenReturn(statement);
		when(statement.execute("SELECT 1")).thenThrow(new SQLException("Authentication failed"));

		HpcException e = assertThrows(HpcException.class,
				() -> trinoConnectionDAO.testConnection("rejected-user", "rejected-pass"));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		verify(connection).close();
		verifyNoInteractions(dataSource);
	}

	/**
	 * A failed test connection is reported as a database error without the credentials, the driver
	 * message or the driver exception as its cause.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testTestConnectionFailure() throws Exception {
		doThrow(new SQLException("Authentication failed for " + USERNAME + "/" + PASSWORD)).when(trinoConnectionDAO)
				.openTestConnection(USERNAME, PASSWORD);

		HpcException e = assertThrows(HpcException.class,
				() -> trinoConnectionDAO.testConnection(USERNAME, PASSWORD));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		assertFalse(e.getMessage().contains(USERNAME));
		assertFalse(e.getMessage().contains(PASSWORD));
		assertNull(e.getCause());
		verifyNoInteractions(dataSource);
	}

	/**
	 * An unchecked driver failure is reported without its message or cause, which may contain the
	 * credentials.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testTestConnectionRuntimeFailureIsRedacted() throws Exception {
		doThrow(new IllegalStateException("driver failure " + USERNAME + " " + PASSWORD)).when(trinoConnectionDAO)
				.openTestConnection(USERNAME, PASSWORD);

		HpcException e = assertThrows(HpcException.class,
				() -> trinoConnectionDAO.testConnection(USERNAME, PASSWORD));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		assertFalse(e.getMessage().contains(USERNAME));
		assertFalse(e.getMessage().contains(PASSWORD));
		assertNull(e.getCause());
		verifyNoInteractions(dataSource);
	}

	/**
	 * New credentials are applied by replacing the pool.
	 */
	@Test
	public void testApplyCredentials() {
		when(dataSource.usesCredentials(USERNAME, PASSWORD)).thenReturn(false);

		trinoConnectionDAO.applyCredentials(USERNAME, PASSWORD);

		verify(dataSource).replacePool(USERNAME, PASSWORD);
	}

	/**
	 * The pool is not replaced when it already uses the credentials, so concurrent Trino queries are
	 * not interrupted.
	 */
	@Test
	public void testApplyUnchangedCredentialsKeepsPool() {
		when(dataSource.usesCredentials(USERNAME, PASSWORD)).thenReturn(true);

		trinoConnectionDAO.applyCredentials(USERNAME, PASSWORD);

		verify(dataSource, never()).replacePool(anyString(), anyString());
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
}
