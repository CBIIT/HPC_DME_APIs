/**
 * HpcOracleDataSourceTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.oracle.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Driver;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Unit tests for {@link HpcOracleDataSource}.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
@ExtendWith(MockitoExtension.class)
public class HpcOracleDataSourceTest {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// Fake credentials and URL used in the tests.
	private static final String USERNAME = "test-oracle-user";
	private static final String PASSWORD = "test-oracle-pass";
	private static final String URL = "jdbc:hpc-test:oracle";

	// The error the mocked driver throws when the pool asks it for a connection.
	private static final String DRIVER_ERROR = "test driver called";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The mocked JDBC driver.
	@Mock
	private Driver driver = null;

	// The data source under test.
	private HpcOracleDataSource dataSource = null;

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/** Create the data source with the mocked driver. */
	@BeforeEach
	public void setUp() {
		dataSource = new HpcOracleDataSource();
		dataSource.setDriver(driver);
		dataSource.setUrl(URL);
	}

	/**
	 * Close the data source.
	 *
	 * @throws SQLException on unexpected failure.
	 */
	@AfterEach
	public void tearDown() throws SQLException {
		dataSource.close();
	}

	/**
	 * Connection requests fail before the credentials are applied, without reaching the driver.
	 *
	 * @throws SQLException on unexpected failure.
	 */
	@Test
	public void testCredentialsNotApplied() throws SQLException {
		SQLException e = assertThrows(SQLException.class, () -> dataSource.getConnection());
		assertEquals(HpcOracleDataSource.CREDENTIALS_NOT_APPLIED_MESSAGE, e.getMessage());
		e = assertThrows(SQLException.class, () -> dataSource.getConnection(USERNAME, PASSWORD));
		assertEquals(HpcOracleDataSource.CREDENTIALS_NOT_APPLIED_MESSAGE, e.getMessage());
		verify(driver, never()).connect(anyString(), any());
	}

	/**
	 * After the credentials are applied, a connection request is delegated to the pool (which asks
	 * the driver) with the applied credentials.
	 *
	 * @throws SQLException on unexpected failure.
	 */
	@Test
	public void testCredentialsApplied() throws SQLException {
		when(driver.connect(anyString(), any())).thenThrow(new SQLException(DRIVER_ERROR));

		dataSource.applyCredentials(USERNAME, PASSWORD);

		assertEquals(USERNAME, dataSource.getUsername());
		assertEquals(PASSWORD, dataSource.getPassword());
		SQLException e = assertThrows(SQLException.class, () -> dataSource.getConnection());
		assertNotEquals(HpcOracleDataSource.CREDENTIALS_NOT_APPLIED_MESSAGE, e.getMessage());
		verify(driver).connect(anyString(), any());
	}

	/**
	 * Revoking the credentials clears them and closes the pool to connection requests again.
	 *
	 * @throws SQLException on unexpected failure.
	 */
	@Test
	public void testRevokeCredentials() throws SQLException {
		dataSource.applyCredentials(USERNAME, PASSWORD);
		dataSource.revokeCredentials();

		assertNull(dataSource.getUsername());
		assertNull(dataSource.getPassword());
		SQLException e = assertThrows(SQLException.class, () -> dataSource.getConnection());
		assertEquals(HpcOracleDataSource.CREDENTIALS_NOT_APPLIED_MESSAGE, e.getMessage());
		verify(driver, never()).connect(anyString(), any());
	}

	/**
	 * Revoking the credentials doesn't wait for a pool initialization that is blocked in the driver
	 * (it holds the pool's monitor and ignores interruption), so connect() can fail closed.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testRevokeCredentialsWhileDriverBlocks() throws Exception {
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		when(driver.connect(anyString(), any())).thenAnswer(invocation -> {
			entered.countDown();
			awaitUninterruptibly(release);
			throw new SQLException(DRIVER_ERROR);
		});
		dataSource.applyCredentials(USERNAME, PASSWORD);
		Thread borrower = new Thread(() -> {
			try {
				dataSource.getConnection().close();
			} catch (SQLException e) {
				// Expected: the driver fails once released.
			}
		});
		borrower.setDaemon(true);
		borrower.start();

		try {
			entered.await();
			borrower.interrupt();
			assertTimeoutPreemptively(Duration.ofSeconds(5), () -> dataSource.revokeCredentials());

			assertNull(dataSource.getUsername());
			assertNull(dataSource.getPassword());
			SQLException e = assertThrows(SQLException.class, () -> dataSource.getConnection());
			assertEquals(HpcOracleDataSource.CREDENTIALS_NOT_APPLIED_MESSAGE, e.getMessage());
		} finally {
			release.countDown();
			borrower.join();
		}
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Wait for a latch, ignoring interruption (like a driver blocked in a socket call).
	 *
	 * @param latch The latch to wait for.
	 */
	private static void awaitUninterruptibly(CountDownLatch latch) {
		boolean interrupted = false;
		while (latch.getCount() > 0) {
			try {
				latch.await();
			} catch (InterruptedException e) {
				interrupted = true;
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
	}
}
