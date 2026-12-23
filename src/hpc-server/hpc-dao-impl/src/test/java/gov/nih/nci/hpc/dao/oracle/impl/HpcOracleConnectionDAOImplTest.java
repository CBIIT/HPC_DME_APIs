/**
 * HpcOracleConnectionDAOImplTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.oracle.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InOrder;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * Unit tests for {@link HpcOracleConnectionDAOImpl}.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
@ExtendWith(MockitoExtension.class)
public class HpcOracleConnectionDAOImplTest {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// Fake credentials and key used in the tests.
	private static final String USERNAME = "test-oracle-user";
	private static final String PASSWORD = "test-oracle-pass";
	private static final String KEY = "0123456789abcdef";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The mocked Oracle data source.
	@Mock
	private HpcOracleDataSource dataSource = null;

	// The mocked Oracle encryptor.
	@Mock
	private HpcEncryptor encryptor = null;

	// The mocked Oracle connection.
	@Mock
	private Connection connection = null;

	// The DAO under test.
	@InjectMocks
	private HpcOracleConnectionDAOImpl oracleConnectionDAO = null;

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/** Spy the DAO so tests can substitute only its direct test connection. */
	@BeforeEach
	public void setUp() {
		oracleConnectionDAO = spy(oracleConnectionDAO);
	}

	/**
	 * Connect applies the key, validates and closes a direct test connection, then opens the pool
	 * by applying the verified credentials.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnect() throws Exception {
		doReturn(connection).when(oracleConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		when(connection.isValid(30)).thenReturn(true);

		oracleConnectionDAO.connect(USERNAME, PASSWORD, KEY);

		InOrder order = inOrder(encryptor, dataSource, oracleConnectionDAO, connection);
		order.verify(encryptor).setKey(KEY);
		order.verify(oracleConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		order.verify(connection).isValid(30);
		order.verify(connection).close();
		order.verify(dataSource).applyCredentials(USERNAME, PASSWORD);
		verify(dataSource, never()).revokeCredentials();
		verify(encryptor, never()).clearKey();
	}

	/**
	 * Empty arguments are rejected with a message naming the argument, before anything is applied.
	 */
	@Test
	public void testConnectEmptyArguments() {
		assertEmptyArgument("username", () -> oracleConnectionDAO.connect("", PASSWORD, KEY));
		assertEmptyArgument("username", () -> oracleConnectionDAO.connect(null, PASSWORD, KEY));
		assertEmptyArgument("password", () -> oracleConnectionDAO.connect(USERNAME, "", KEY));
		assertEmptyArgument("password", () -> oracleConnectionDAO.connect(USERNAME, null, KEY));
		assertEmptyArgument("encryption key", () -> oracleConnectionDAO.connect(USERNAME, PASSWORD, ""));
		assertEmptyArgument("encryption key", () -> oracleConnectionDAO.connect(USERNAME, PASSWORD, null));
		verifyNoInteractions(encryptor, dataSource);
	}

	/**
	 * An empty-argument rejection happens before the one-time connect attempt is consumed.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectCanRetryAfterEmptyArgumentRejection() throws Exception {
		assertEmptyArgument("username", () -> oracleConnectionDAO.connect("", PASSWORD, KEY));
		doReturn(connection).when(oracleConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		when(connection.isValid(30)).thenReturn(true);

		oracleConnectionDAO.connect(USERNAME, PASSWORD, KEY);

		verify(encryptor).setKey(KEY);
		verify(dataSource).applyCredentials(USERNAME, PASSWORD);
	}

	/**
	 * A key rejected by AES fails the connect with the encryptor error (which has no key), and the
	 * credentials are not applied.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectInvalidKey() throws Exception {
		doThrow(new HpcException("Invalid Oracle encryption key (AES requires 16, 24 or 32 bytes)",
				HpcErrorType.SPRING_CONFIGURATION_ERROR)).when(encryptor).setKey("short-key");

		HpcException e = assertThrows(HpcException.class,
				() -> oracleConnectionDAO.connect(USERNAME, PASSWORD, "short-key"));

		assertEquals(HpcErrorType.SPRING_CONFIGURATION_ERROR, e.getErrorType());
		assertFalse(e.getMessage().contains("short-key"));
		verify(dataSource, never()).applyCredentials(anyString(), anyString());
		verify(dataSource, never()).getConnection();
		verify(encryptor, never()).clearKey();
	}

	/**
	 * A test connection failure revokes the credentials, clears the key and fails with DATABASE_ERROR /
	 * ORACLE, without the driver text, the username or the password.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectFailure() throws Exception {
		SQLException driverException = new SQLException("ORA-01017: invalid username/password " + USERNAME, "72000",
				1017);
		doThrow(new SQLException("Cannot create PoolableConnectionFactory (" + driverException.getMessage() + ")",
				driverException)).when(oracleConnectionDAO).openTestConnection(USERNAME, PASSWORD);

		HpcException e = assertThrows(HpcException.class, () -> oracleConnectionDAO.connect(USERNAME, PASSWORD, KEY));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		assertEquals(HpcIntegratedSystem.ORACLE, e.getIntegratedSystem());
		assertFalse(e.getMessage().contains("ORA-01017"));
		assertFalse(e.getMessage().contains(USERNAME));
		assertFalse(e.getMessage().contains(PASSWORD));
		assertNull(e.getCause());
		verify(dataSource).revokeCredentials();
		verify(dataSource, never()).applyCredentials(anyString(), anyString());
		verify(encryptor).clearKey();
	}

	/**
	 * An unexpected runtime failure after the key was set is reported without its message or cause;
	 * the credentials are revoked and the key is cleared.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectRuntimeFailureFailsClosed() throws Exception {
		IllegalStateException failure = new IllegalStateException(
				"driver failure " + USERNAME + " " + PASSWORD);
		doThrow(failure).when(oracleConnectionDAO).openTestConnection(USERNAME, PASSWORD);

		HpcException e = assertThrows(HpcException.class,
				() -> oracleConnectionDAO.connect(USERNAME, PASSWORD, KEY));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		assertNull(e.getCause());
		assertFalse(e.getMessage().contains(USERNAME));
		assertFalse(e.getMessage().contains(PASSWORD));
		verify(dataSource).revokeCredentials();
		verify(encryptor).clearKey();
	}

	/**
	 * A test connection that doesn't open within the timeout (e.g. an unreachable host) fails the
	 * connect with its own DATABASE_ERROR / ORACLE message instead of blocking, and fails closed.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectTimeoutFailsClosed() throws Exception {
		CountDownLatch release = new CountDownLatch(1);
		doAnswer(invocation -> {
			release.await();
			return connection;
		}).when(oracleConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		oracleConnectionDAO.testConnectionTimeoutSeconds = 1;

		try {
			HpcException e = assertTimeoutPreemptively(Duration.ofSeconds(10),
					() -> assertThrows(HpcException.class, () -> oracleConnectionDAO.connect(USERNAME, PASSWORD, KEY)));

			assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
			assertEquals(HpcIntegratedSystem.ORACLE, e.getIntegratedSystem());
			assertTrue(e.getMessage().contains("Timed out after 1 seconds"), e.getMessage());
			assertNull(e.getCause());
			verify(dataSource).revokeCredentials();
			verify(encryptor).clearKey();
		} finally {
			release.countDown();
		}
	}

	/**
	 * An invalid test connection is handled as a connection failure and the connection is closed.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectInvalidConnection() throws Exception {
		doReturn(connection).when(oracleConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		when(connection.isValid(30)).thenReturn(false);

		HpcException e = assertThrows(HpcException.class, () -> oracleConnectionDAO.connect(USERNAME, PASSWORD, KEY));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		verify(connection).close();
		verify(dataSource).revokeCredentials();
		verify(encryptor).clearKey();
	}

	/**
	 * A second connect after a successful one is rejected (the credentials and key are applied once).
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectCalledTwice() throws Exception {
		doReturn(connection).when(oracleConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		when(connection.isValid(30)).thenReturn(true);
		oracleConnectionDAO.connect(USERNAME, PASSWORD, KEY);

		HpcException e = assertThrows(HpcException.class, () -> oracleConnectionDAO.connect(USERNAME, PASSWORD, KEY));

		assertEquals(HpcErrorType.UNEXPECTED_ERROR, e.getErrorType());
		verify(encryptor).setKey(KEY);
		verify(dataSource).applyCredentials(USERNAME, PASSWORD);
	}

	/**
	 * A retry after a failed first connect is rejected, with a message that says a restart is needed
	 * (not that the previous attempt succeeded), without reapplying the key or credentials, or
	 * requesting another connection.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectRetryAfterFailure() throws Exception {
		doThrow(new SQLException("ORA-01017", "72000", 1017)).when(oracleConnectionDAO)
				.openTestConnection(USERNAME, PASSWORD);
		HpcException first = assertThrows(HpcException.class,
				() -> oracleConnectionDAO.connect(USERNAME, PASSWORD, KEY));
		assertEquals(HpcErrorType.DATABASE_ERROR, first.getErrorType());

		HpcException e = assertThrows(HpcException.class, () -> oracleConnectionDAO.connect(USERNAME, PASSWORD, KEY));

		assertEquals(HpcErrorType.UNEXPECTED_ERROR, e.getErrorType());
		assertTrue(e.getMessage().contains("succeeded or failed"));
		assertTrue(e.getMessage().contains("restart the application"));
		verify(encryptor).setKey(KEY);
		verify(dataSource, never()).applyCredentials(anyString(), anyString());
		verify(oracleConnectionDAO).openTestConnection(USERNAME, PASSWORD);
		verify(dataSource, never()).getConnection();
		verify(dataSource).revokeCredentials();
		verify(encryptor).clearKey();
	}

	/**
	 * A driver that blocks and ignores interruption in the direct test connection doesn't block
	 * connect(): it times out and fails closed, and pool close returns before the driver is released.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testConnectBlockingDriverFailsClosed() throws Exception {
		CountDownLatch release = new CountDownLatch(1);
		Driver driver = mock(Driver.class);
		when(driver.connect(anyString(), any())).thenAnswer(invocation -> {
			while (release.getCount() > 0) {
				try {
					release.await();
				} catch (InterruptedException e) {
					// Ignored, like a driver blocked in a socket call.
				}
			}
			throw new SQLException("test driver released");
		});
		HpcOracleDataSource pool = new HpcOracleDataSource();
		when(driver.acceptsURL("jdbc:hpc-test:oracle")).thenReturn(true);
		DriverManager.registerDriver(driver);
		pool.setDriverClassName("oracle.jdbc.driver.OracleDriver");
		pool.setUrl("jdbc:hpc-test:oracle");
		HpcOracleConnectionDAOImpl dao = new HpcOracleConnectionDAOImpl();
		setField(dao, "dataSource", pool);
		setField(dao, "encryptor", encryptor);
		dao.testConnectionTimeoutSeconds = 1;

		try {
			HpcException e = assertTimeoutPreemptively(Duration.ofSeconds(10),
					() -> assertThrows(HpcException.class, () -> dao.connect(USERNAME, PASSWORD, KEY)));

			assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
			assertTrue(e.getMessage().contains("Timed out after 1 seconds"), e.getMessage());
			assertNull(pool.getUsername());
			assertNull(pool.getPassword());
			SQLException notApplied = assertThrows(SQLException.class, () -> pool.getConnection());
			assertEquals(HpcOracleDataSource.CREDENTIALS_NOT_APPLIED_MESSAGE, notApplied.getMessage());
			ArgumentCaptor<Properties> properties = ArgumentCaptor.forClass(Properties.class);
			verify(driver).connect(org.mockito.ArgumentMatchers.eq("jdbc:hpc-test:oracle"), properties.capture());
			assertEquals("30000", properties.getValue().getProperty("oracle.net.CONNECT_TIMEOUT"));
			assertEquals("30000", properties.getValue().getProperty("oracle.net.OUTBOUND_CONNECT_TIMEOUT"));
			assertTimeoutPreemptively(Duration.ofSeconds(2), pool::close);
			verify(encryptor).clearKey();
		} finally {
			release.countDown();
			pool.close();
			DriverManager.deregisterDriver(driver);
		}
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Set a private field of the DAO under test (for a DAO built with a real data source).
	 *
	 * @param target The object.
	 * @param name   The field name.
	 * @param value  The value.
	 * @throws ReflectiveOperationException If the field can't be set.
	 */
	private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	/**
	 * Assert that a connect call fails with INVALID_REQUEST_INPUT naming the empty argument.
	 *
	 * @param argumentName The expected argument name in the message.
	 * @param call         The connect call.
	 */
	private void assertEmptyArgument(String argumentName, Executable call) {
		HpcException e = assertThrows(HpcException.class, call);
		assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, e.getErrorType());
		assertTrue(e.getMessage().endsWith(argumentName), e.getMessage());
	}
}
