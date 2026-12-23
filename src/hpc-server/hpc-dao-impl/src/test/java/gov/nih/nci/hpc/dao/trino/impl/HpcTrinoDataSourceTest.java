/**
 * HpcTrinoDataSourceTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.trino.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.apache.commons.dbcp2.BasicDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link HpcTrinoDataSource}.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcTrinoDataSourceTest {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// Fake credentials used in the tests.
	private static final String USERNAME = "test-user";
	private static final String PASSWORD = "test-pass";

	// The configured URL.
	private static final String URL = "jdbc:trino://localhost:8443/vast";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The pools the data source under test creates (when not empty; otherwise real pools).
	private final Deque<BasicDataSource> poolsToCreate = new ArrayDeque<>();

	// The pools the data source under test created.
	private final List<BasicDataSource> createdPools = new ArrayList<>();

	// The data source under test.
	private HpcTrinoDataSource dataSource = null;

	// ---------------------------------------------------------------------//
	// Test Setup
	// ---------------------------------------------------------------------//

	/** Create the data source under test, recording the pools it creates. */
	@BeforeEach
	public void setUp() {
		dataSource = new HpcTrinoDataSource() {
			@Override
			BasicDataSource createPool() {
				final BasicDataSource pool = poolsToCreate.isEmpty() ? super.createPool() : poolsToCreate.poll();
				createdPools.add(pool);
				return pool;
			}
		};
		dataSource.setDriverClassName("io.trino.jdbc.TrinoDriver");
		dataSource.setUrl(URL);
		dataSource.setMaxTotal(7);
	}

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/**
	 * Connection requests fail until credentials are applied.
	 */
	@Test
	public void testGetConnectionBeforeCredentials() {
		SQLException e = assertThrows(SQLException.class, () -> dataSource.getConnection());

		assertEquals(HpcTrinoDataSource.CREDENTIALS_NOT_APPLIED_MESSAGE, e.getMessage());
		assertFalse(dataSource.usesCredentials(USERNAME, PASSWORD));
	}

	/**
	 * Replacing the pool configures a new pool with the credentials (without connecting), and closes
	 * the previous pool.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testReplacePool() throws Exception {
		dataSource.replacePool(USERNAME, PASSWORD);

		BasicDataSource first = createdPools.get(0);
		assertEquals("io.trino.jdbc.TrinoDriver", first.getDriverClassName());
		assertEquals(URL, first.getUrl());
		assertEquals(7, first.getMaxTotal());
		assertTrue(dataSource.usesCredentials(USERNAME, PASSWORD));
		assertFalse(dataSource.usesCredentials(USERNAME, "other-pass"));

		dataSource.replacePool("new-user", "new-pass");

		assertTrue(first.isClosed());
		assertFalse(createdPools.get(1).isClosed());
		assertTrue(dataSource.usesCredentials("new-user", "new-pass"));
		assertFalse(dataSource.usesCredentials(USERNAME, PASSWORD));

		dataSource.close();
		assertTrue(createdPools.get(1).isClosed());
	}

	/**
	 * Connections are borrowed from the current pool.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testGetConnectionFromCurrentPool() throws Exception {
		BasicDataSource first = mock(BasicDataSource.class);
		BasicDataSource second = mock(BasicDataSource.class);
		Connection connection = mock(Connection.class);
		when(second.getConnection()).thenReturn(connection);
		poolsToCreate.add(first);
		poolsToCreate.add(second);

		dataSource.replacePool(USERNAME, PASSWORD);
		dataSource.replacePool("new-user", "new-pass");

		assertSame(connection, dataSource.getConnection());
		verify(first).close();
		verify(first, never()).getConnection();
	}

	/**
	 * A connection request that reads the pool just before it is replaced and closed is retried on
	 * the new pool; other pool failures propagate.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testGetConnectionRetriesOnReplacedPool() throws Exception {
		BasicDataSource first = mock(BasicDataSource.class);
		BasicDataSource second = mock(BasicDataSource.class);
		Connection connection = mock(Connection.class);
		poolsToCreate.add(first);
		poolsToCreate.add(second);
		dataSource.replacePool(USERNAME, PASSWORD);
		when(first.getConnection()).thenAnswer(invocation -> {
			dataSource.replacePool("new-user", "new-pass");
			throw new SQLException("Data source is closed");
		});
		when(first.isClosed()).thenReturn(true);
		when(second.getConnection()).thenReturn(connection);

		assertSame(connection, dataSource.getConnection());

		SQLException failure = new SQLException("Trino unavailable");
		when(second.getConnection()).thenThrow(failure);
		assertSame(failure, assertThrows(SQLException.class, () -> dataSource.getConnection()));
	}

	/**
	 * A connection request whose retry pool is also replaced and closed (two reloads in a row) is
	 * retried again on the newest pool.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testGetConnectionRetriesAfterSuccessiveReplacements() throws Exception {
		BasicDataSource first = mock(BasicDataSource.class);
		BasicDataSource second = mock(BasicDataSource.class);
		BasicDataSource third = mock(BasicDataSource.class);
		Connection connection = mock(Connection.class);
		poolsToCreate.add(first);
		poolsToCreate.add(second);
		poolsToCreate.add(third);
		dataSource.replacePool(USERNAME, PASSWORD);
		when(first.getConnection()).thenAnswer(invocation -> {
			dataSource.replacePool("second-user", "second-pass");
			throw new SQLException("Data source is closed");
		});
		when(first.isClosed()).thenReturn(true);
		when(second.getConnection()).thenAnswer(invocation -> {
			dataSource.replacePool("third-user", "third-pass");
			throw new SQLException("Data source is closed");
		});
		when(second.isClosed()).thenReturn(true);
		when(third.getConnection()).thenReturn(connection);

		assertSame(connection, dataSource.getConnection());
	}

	/**
	 * A failure to close the replaced pool doesn't fail the replacement.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testReplacePoolCloseFailure() throws Exception {
		BasicDataSource first = mock(BasicDataSource.class);
		doThrow(new SQLException("close failed")).when(first).close();
		poolsToCreate.add(first);
		dataSource.replacePool(USERNAME, PASSWORD);

		dataSource.replacePool("new-user", "new-pass");

		assertTrue(dataSource.usesCredentials("new-user", "new-pass"));
	}
}
