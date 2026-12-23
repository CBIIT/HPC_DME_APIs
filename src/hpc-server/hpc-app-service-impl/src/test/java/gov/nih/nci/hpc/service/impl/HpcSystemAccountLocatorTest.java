/**
 * HpcSystemAccountLocatorTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import gov.nih.nci.hpc.dao.HpcGlobusTransferTaskDAO;
import gov.nih.nci.hpc.dao.HpcSystemAccountDAO;
import gov.nih.nci.hpc.dao.HpcTrinoConnectionDAO;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccount;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccountProperty;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.integration.HpcSecretsProxy;

/**
 * Unit tests for {@link HpcSystemAccountLocator} reading the AWS and Trino credentials from the
 * secrets store.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
@ExtendWith(MockitoExtension.class)
public class HpcSystemAccountLocatorTest {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// The S3 data management configuration classifier of the AWS row.
	private static final String AWS_CLASSIFIER = "test-classifier";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The mocked system account DAO.
	@Mock
	private HpcSystemAccountDAO systemAccountDAO = null;

	// The mocked Globus transfer task DAO.
	@Mock
	private HpcGlobusTransferTaskDAO globusTransferDAO = null;

	// The mocked data management configuration locator.
	@Mock
	private HpcDataManagementConfigurationLocator dataMgmtConfigLocator = null;

	// The mocked secrets store proxy.
	@Mock
	private HpcSecretsProxy secretsProxy = null;

	// The mocked Trino connection DAO.
	@Mock
	private HpcTrinoConnectionDAO trinoConnectionDAO = null;

	// The mocked Oracle transaction template.
	@Mock
	private TransactionTemplate oracleTransactionTemplate = null;

	// Whether the stubbed transaction was rolled back (the callback threw).
	private boolean rolledBack = false;

	// The locator under test.
	@InjectMocks
	private HpcSystemAccountLocator systemAccountLocator = null;

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/**
	 * Reload preparation uses the shared writer lock but not the publication lock; publication uses
	 * the short-held lock shared with transfer readers.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testReloadSeparatesWriterAndPublicationLocks() throws HpcException {
		when(dataMgmtConfigLocator.prepare()).thenAnswer(invocation -> {
			assertTrue(Thread.holdsLock(HpcDataManagementConfigurationLocator.RELOAD_LOCK));
			assertFalse(Thread.holdsLock(HpcDataManagementConfigurationLocator.PUBLICATION_LOCK));
			return null;
		});
		doAnswer(invocation -> {
			assertTrue(Thread.holdsLock(HpcDataManagementConfigurationLocator.RELOAD_LOCK));
			assertTrue(Thread.holdsLock(HpcDataManagementConfigurationLocator.PUBLICATION_LOCK));
			return null;
		}).when(dataMgmtConfigLocator).publish(any());

		systemAccountLocator.reload();
	}

	/**
	 * Transfer readers capture both published snapshots under the publication lock, then perform
	 * Globus usage queries without holding it.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testTransferReadersReleasePublicationLockBeforeGlobusQuery() throws HpcException {
		lenient().when(systemAccountDAO.getSystemAccount(HpcIntegratedSystem.GLOBUS)).thenReturn(List.of());
		lenient().when(systemAccountDAO.getSystemAccount(HpcDataTransferType.GLOBUS)).thenReturn(List.of(
				account(HpcIntegratedSystem.GLOBUS, "globus-1", "password-1", "DEFAULT"),
				account(HpcIntegratedSystem.GLOBUS, "globus-2", "password-2", "DEFAULT")));
		when(dataMgmtConfigLocator.snapshot()).thenAnswer(invocation -> {
			assertTrue(Thread.holdsLock(HpcDataManagementConfigurationLocator.PUBLICATION_LOCK));
			return new HpcDataManagementConfigurationLocator.Configurations(
					java.util.Map.of(), java.util.Map.of(), java.util.Set.of(), java.util.Map.of(),
					java.util.Map.of());
		});
		when(globusTransferDAO.getGlobusAccountsUsed()).thenAnswer(invocation -> {
			assertFalse(Thread.holdsLock(HpcDataManagementConfigurationLocator.PUBLICATION_LOCK));
			return List.of();
		});
		systemAccountLocator.reload();

		assertEquals("globus-1", systemAccountLocator
				.getSystemAccount(HpcDataTransferType.GLOBUS, "config").getUsername());
		assertEquals(2, systemAccountLocator.getSystemAccountCount("config"));
		verify(dataMgmtConfigLocator, times(2)).snapshot();
	}

	/**
	 * A reload that shrinks the Globus accounts from a pool to one account, or removes them all,
	 * returns the correct count without looking up a nonexistent pooled map.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testGlobusAccountCountAfterPoolShrinks() throws HpcException {
		when(dataMgmtConfigLocator.snapshot()).thenReturn(new HpcDataManagementConfigurationLocator.Configurations(
				java.util.Map.of(), java.util.Map.of(), java.util.Set.of(), java.util.Map.of(),
				java.util.Map.of()));
		lenient().when(systemAccountDAO.getSystemAccount(HpcDataTransferType.GLOBUS)).thenReturn(
				List.of(account(HpcIntegratedSystem.GLOBUS, "globus-1", "password-1", "DEFAULT"),
						account(HpcIntegratedSystem.GLOBUS, "globus-2", "password-2", "DEFAULT")),
				List.of(account(HpcIntegratedSystem.GLOBUS, "globus-1", "password-1", "DEFAULT")),
				List.of());

		systemAccountLocator.reload();
		assertEquals(2, systemAccountLocator.getSystemAccountCount("config"));

		systemAccountLocator.reload();
		assertEquals(1, systemAccountLocator.getSystemAccountCount("config"));

		systemAccountLocator.reload();
		assertEquals(0, systemAccountLocator.getSystemAccountCount("config"));
	}

	/**
	 * Stub the DB rows (AWS by system and by S3 data transfer type, with ignored DB credentials, and
	 * an iRODS account) and the secrets.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@BeforeEach
	public void setUp() throws HpcException {
		ReflectionTestUtils.setField(systemAccountLocator, "trinoAvailable", true);

		lenient().when(systemAccountDAO.getSystemAccount(HpcIntegratedSystem.AWS))
				.thenAnswer(invocation -> List.of(awsRow()));
		lenient().when(systemAccountDAO.getSystemAccount(HpcDataTransferType.S_3))
				.thenAnswer(invocation -> List.of(awsRow()));
		lenient().when(systemAccountDAO.getSystemAccount(HpcIntegratedSystem.IRODS))
				.thenAnswer(invocation -> List.of(account(HpcIntegratedSystem.IRODS, "db-irods-user",
						"db-irods-pass", null)));

		stubSecret(HpcIntegratedSystem.AWS, "test-aws-user", "test-aws-pass");
		stubSecret(HpcIntegratedSystem.TRINO, "test-trino-user", "test-trino-pass");
	}

	/**
	 * The AWS accounts get the AWS secret credentials while the data transfer type and classifier
	 * come from the DB row; other systems keep their DB credentials; Trino is connected with the
	 * Trino secret; the DB is never written; the AWS secret is read once.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testReload() throws HpcException {
		systemAccountLocator.reload();

		HpcIntegratedSystemAccount aws = systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS);
		assertEquals("test-aws-user", aws.getUsername());
		assertEquals("test-aws-pass", aws.getPassword());

		HpcIntegratedSystemAccount s3 = systemAccountLocator.getSystemAccount(HpcDataTransferType.S_3, "any");
		assertEquals("test-aws-user", s3.getUsername());
		assertEquals("test-aws-pass", s3.getPassword());
		assertEquals(HpcIntegratedSystem.AWS, s3.getIntegratedSystem());
		assertEquals(AWS_CLASSIFIER, s3.getProperties().get(0).getValue());

		HpcIntegratedSystemAccount irods = systemAccountLocator.getSystemAccount(HpcIntegratedSystem.IRODS);
		assertEquals("db-irods-user", irods.getUsername());
		assertEquals("db-irods-pass", irods.getPassword());

		InOrder order = inOrder(trinoConnectionDAO, dataMgmtConfigLocator);
		order.verify(trinoConnectionDAO).testConnection("test-trino-user", "test-trino-pass");
		order.verify(dataMgmtConfigLocator).prepare();
		order.verify(trinoConnectionDAO).applyCredentials("test-trino-user", "test-trino-pass");
		order.verify(dataMgmtConfigLocator).publish(any());
		verify(secretsProxy, times(1)).getSystemAccountCredentials(HpcIntegratedSystem.AWS);
		verify(dataMgmtConfigLocator).publish(any());
		verifyNoDBWrites();
	}

	/**
	 * When Trino is not available, the Trino secret is not read and Trino is not connected.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testTrinoNotAvailable() throws HpcException {
		ReflectionTestUtils.setField(systemAccountLocator, "trinoAvailable", false);

		systemAccountLocator.reload();

		verify(secretsProxy, never()).getSystemAccountCredentials(HpcIntegratedSystem.TRINO);
		verify(trinoConnectionDAO, never()).testConnection(anyString(), anyString());
		verify(trinoConnectionDAO, never()).applyCredentials(anyString(), anyString());
		assertEquals("test-aws-user",
				systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS).getUsername());
	}

	/**
	 * When there is no AWS row, the AWS secret is not read.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testNoAwsAccount() throws HpcException {
		lenient().when(systemAccountDAO.getSystemAccount(HpcIntegratedSystem.AWS)).thenReturn(List.of());
		lenient().when(systemAccountDAO.getSystemAccount(HpcDataTransferType.S_3)).thenReturn(List.of());

		systemAccountLocator.reload();

		verify(secretsProxy, never()).getSystemAccountCredentials(HpcIntegratedSystem.AWS);
		verify(trinoConnectionDAO).testConnection("test-trino-user", "test-trino-pass");
		verify(trinoConnectionDAO).applyCredentials("test-trino-user", "test-trino-pass");
	}

	/**
	 * A secrets store failure on reload propagates, keeps the previously published accounts and
	 * does not reload the data management configuration.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testSecretFailureKeepsPreviousAccounts() throws HpcException {
		systemAccountLocator.reload();
		HpcIntegratedSystemAccount published = systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS);

		HpcException failure = new HpcException("Secret DEV/AWS for system AWS was not found in the secrets store",
				HpcErrorType.SPRING_CONFIGURATION_ERROR);
		when(secretsProxy.getSystemAccountCredentials(HpcIntegratedSystem.AWS)).thenThrow(failure);

		assertSame(failure, assertThrows(HpcException.class, () -> systemAccountLocator.reload()));
		assertSame(published, systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS));
		assertEquals("test-aws-pass", systemAccountLocator.getSystemAccount(HpcDataTransferType.S_3, "any")
				.getPassword());
		verify(dataMgmtConfigLocator, times(1)).publish(any());
	}

	/**
	 * A Trino test query failure on reload propagates, keeps the previously published accounts and
	 * data management configuration, and does not apply the Trino credentials.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testTrinoTestQueryFailureKeepsPreviousAccounts() throws HpcException {
		systemAccountLocator.reload();
		HpcIntegratedSystemAccount published = systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS);

		stubSecret(HpcIntegratedSystem.AWS, "test-aws-user-2", "test-aws-pass-2");
		stubSecret(HpcIntegratedSystem.TRINO, "test-trino-user-2", "test-trino-pass-2");
		doThrow(new HpcException("Failed to connect to Trino DB", HpcErrorType.DATABASE_ERROR))
				.when(trinoConnectionDAO).testConnection(anyString(), anyString());

		assertEquals(HpcErrorType.DATABASE_ERROR,
				assertThrows(HpcException.class, () -> systemAccountLocator.reload()).getErrorType());
		assertSame(published, systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS));
		assertEquals("test-aws-user", systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS).getUsername());
		verify(trinoConnectionDAO, never()).applyCredentials("test-trino-user-2", "test-trino-pass-2");
		verify(dataMgmtConfigLocator, times(1)).publish(any());
	}

	/**
	 * Successive reloads publish rotated AWS credentials and connect Trino with rotated Trino
	 * credentials, without writing to the DB.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testReloadAfterRotation() throws HpcException {
		systemAccountLocator.reload();

		stubSecret(HpcIntegratedSystem.AWS, "test-aws-user-2", "test-aws-pass-2");
		stubSecret(HpcIntegratedSystem.TRINO, "test-trino-user-2", "test-trino-pass-2");
		systemAccountLocator.reload();

		HpcIntegratedSystemAccount aws = systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS);
		assertEquals("test-aws-user-2", aws.getUsername());
		assertEquals("test-aws-pass-2", aws.getPassword());
		assertEquals("test-aws-pass-2",
				systemAccountLocator.getSystemAccount(HpcDataTransferType.S_3, "any").getPassword());
		verify(trinoConnectionDAO).applyCredentials("test-trino-user", "test-trino-pass");
		verify(trinoConnectionDAO).applyCredentials("test-trino-user-2", "test-trino-pass-2");
		verify(dataMgmtConfigLocator, times(2)).publish(any());
		verifyNoDBWrites();
	}

	/**
	 * Reload never reads the startup secrets (Oracle, LDAP, JWT): they are read once, at startup, by
	 * the secrets loader.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testReloadDoesNotReadStartupSecrets() throws HpcException {
		systemAccountLocator.reload();
		systemAccountLocator.reload();

		for (HpcIntegratedSystem system : List.of(HpcIntegratedSystem.ORACLE, HpcIntegratedSystem.LDAP,
				HpcIntegratedSystem.JWT)) {
			verify(secretsProxy, never()).getSecret(eq(system), any());
			verify(secretsProxy, never()).getSystemAccountCredentials(system);
		}
	}

	/**
	 * A write and the reload that follows it run in one transaction: the reload (including the Trino
	 * test query and loading the data management configurations) is prepared inside it and sees the
	 * write; the Trino credentials, the new accounts and the configurations are applied only after
	 * the commit.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testWriteAndReload() throws HpcException {
		systemAccountLocator.reload();
		stubSecret(HpcIntegratedSystem.AWS, "test-aws-user-2", "test-aws-pass-2");
		stubSecret(HpcIntegratedSystem.TRINO, "test-trino-user-2", "test-trino-pass-2");
		when(oracleTransactionTemplate.execute(any())).thenAnswer(invocation -> {
			assertTrue(Thread.holdsLock(HpcDataManagementConfigurationLocator.RELOAD_LOCK));
			assertFalse(Thread.holdsLock(HpcDataManagementConfigurationLocator.PUBLICATION_LOCK));
			Object prepared = ((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(null);
			// Before the commit: verified and loaded, but nothing applied.
			verify(trinoConnectionDAO).testConnection("test-trino-user-2", "test-trino-pass-2");
			verify(dataMgmtConfigLocator, times(2)).prepare();
			verify(trinoConnectionDAO, never()).applyCredentials("test-trino-user-2", "test-trino-pass-2");
			verify(dataMgmtConfigLocator, times(1)).publish(any());
			assertEquals("test-aws-user", systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS)
					.getUsername());
			return prepared;
		});

		systemAccountLocator.writeAndReload(() -> {
			systemAccountDAO.update(awsRow(), HpcDataTransferType.S_3, AWS_CLASSIFIER);
			assertEquals("test-aws-user", systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS)
					.getUsername());
		});

		assertEquals("test-aws-user-2", systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS).getUsername());
		verify(oracleTransactionTemplate).execute(any());
		verify(systemAccountDAO).update(any(), any(), any());
		verify(trinoConnectionDAO).applyCredentials("test-trino-user-2", "test-trino-pass-2");
		verify(dataMgmtConfigLocator, times(2)).publish(any());
	}

	/**
	 * A system account write whose reload reads Trino credentials the pool already uses doesn't run
	 * the Trino test query, so it doesn't depend on Trino being reachable; it is still committed and
	 * published.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testWriteAndReloadWithUnchangedTrinoCredentialsSkipsTestQuery() throws HpcException {
		systemAccountLocator.reload();
		verify(trinoConnectionDAO).testConnection("test-trino-user", "test-trino-pass");
		when(trinoConnectionDAO.usesCredentials("test-trino-user", "test-trino-pass")).thenReturn(true);
		lenient().doThrow(new HpcException("Failed to connect to Trino DB", HpcErrorType.DATABASE_ERROR))
				.when(trinoConnectionDAO).testConnection(anyString(), anyString());
		stubSecret(HpcIntegratedSystem.AWS, "test-aws-user-2", "test-aws-pass-2");
		when(oracleTransactionTemplate.execute(any()))
				.thenAnswer(invocation -> ((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(null));

		systemAccountLocator.writeAndReload(() -> systemAccountDAO.update(awsRow(), HpcDataTransferType.S_3,
				AWS_CLASSIFIER));

		verify(trinoConnectionDAO, times(1)).testConnection(anyString(), anyString());
		assertEquals("test-aws-user-2", systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS).getUsername());
		verify(dataMgmtConfigLocator, times(2)).publish(any());
	}

	/**
	 * When the write, reading the AWS secret, the Trino test query or loading the data management
	 * configurations fails, the exception propagates unchanged, the transaction rolls back, the
	 * previous accounts and configurations stay published and the Trino credentials are not applied.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testWriteAndReloadFailureRollsBack() throws HpcException {
		systemAccountLocator.reload();
		HpcIntegratedSystemAccount published = systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS);
		stubTransaction();

		HpcException writeFailure = new HpcException("Failed to upsert", HpcErrorType.DATABASE_ERROR);
		assertSame(writeFailure, assertThrows(HpcException.class, () -> systemAccountLocator.writeAndReload(() -> {
			throw writeFailure;
		})));
		assertTrue(rolledBack);

		rolledBack = false;
		HpcException secretFailure = new HpcException("Secret DEV/AWS for system AWS was not found",
				HpcErrorType.SPRING_CONFIGURATION_ERROR);
		when(secretsProxy.getSystemAccountCredentials(HpcIntegratedSystem.AWS)).thenThrow(secretFailure);
		assertSame(secretFailure, assertThrows(HpcException.class,
				() -> systemAccountLocator.writeAndReload(() -> systemAccountDAO.upsert(awsRow(), null, null))));
		assertTrue(rolledBack);

		rolledBack = false;
		doReturn(account(HpcIntegratedSystem.AWS, "test-aws-user-2", "test-aws-pass-2", null)).when(secretsProxy)
				.getSystemAccountCredentials(HpcIntegratedSystem.AWS);
		HpcException configFailure = new HpcException("Duplicate base-path", HpcErrorType.UNEXPECTED_ERROR);
		when(dataMgmtConfigLocator.prepare()).thenThrow(configFailure);
		assertSame(configFailure, assertThrows(HpcException.class,
				() -> systemAccountLocator.writeAndReload(() -> systemAccountDAO.upsert(awsRow(), null, null))));
		assertTrue(rolledBack);

		rolledBack = false;
		HpcException trinoFailure = new HpcException("Failed to connect to Trino DB", HpcErrorType.DATABASE_ERROR);
		doThrow(trinoFailure).when(trinoConnectionDAO).testConnection(anyString(), anyString());
		assertSame(trinoFailure, assertThrows(HpcException.class,
				() -> systemAccountLocator.writeAndReload(() -> systemAccountDAO.upsert(awsRow(), null, null))));
		assertTrue(rolledBack);

		assertSame(published, systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS));
		verify(trinoConnectionDAO, times(1)).applyCredentials(anyString(), anyString());
		verify(dataMgmtConfigLocator, times(1)).publish(any());
	}

	/**
	 * When the commit fails, the previous accounts and configurations stay published, the Trino
	 * credentials are not applied and the error carries no driver exception or message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testWriteAndReloadCommitFailure() throws HpcException {
		assertCommitFailureHandled(new TransactionSystemException("Could not commit JDBC transaction",
				new SQLException("ORA-01017: invalid password secret-text", "28000", 1017)));
	}

	/**
	 * A commit failure translated by the JdbcTransactionManager into a DataAccessException (whose
	 * message includes the driver message) is handled like any other transaction failure.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testWriteAndReloadTranslatedCommitFailure() throws HpcException {
		assertCommitFailureHandled(new UncategorizedSQLException("Commit", null,
				new SQLException("ORA-01017: invalid password secret-text", "28000", 1017)));
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Stub the secrets store proxy to return credentials for a system.
	 *
	 * @param system   The integrated system.
	 * @param username The secret username.
	 * @param password The secret password.
	 * @throws HpcException never (declared by the stubbed method).
	 */
	private void stubSecret(HpcIntegratedSystem system, String username, String password) throws HpcException {
		lenient().when(secretsProxy.getSystemAccountCredentials(system))
				.thenReturn(account(system, username, password, null));
	}

	/**
	 * Stub the transaction template to run the callback and then fail the commit, and check that the
	 * failure is reported without the driver exception or message and that nothing is applied.
	 *
	 * @param commitFailure The exception the commit throws.
	 * @throws HpcException on unexpected failure.
	 */
	private void assertCommitFailureHandled(RuntimeException commitFailure) throws HpcException {
		systemAccountLocator.reload();
		HpcIntegratedSystemAccount published = systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS);
		stubSecret(HpcIntegratedSystem.AWS, "test-aws-user-2", "test-aws-pass-2");
		stubSecret(HpcIntegratedSystem.TRINO, "test-trino-user-2", "test-trino-pass-2");
		when(oracleTransactionTemplate.execute(any())).thenAnswer(invocation -> {
			((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(null);
			throw commitFailure;
		});

		HpcException e = assertThrows(HpcException.class,
				() -> systemAccountLocator.writeAndReload(() -> systemAccountDAO.upsert(awsRow(), null, null)));

		assertEquals(HpcErrorType.DATABASE_ERROR, e.getErrorType());
		assertNull(e.getCause());
		assertFalse(e.getMessage().contains("secret-text"));
		assertSame(published, systemAccountLocator.getSystemAccount(HpcIntegratedSystem.AWS));
		verify(trinoConnectionDAO, never()).applyCredentials("test-trino-user-2", "test-trino-pass-2");
		verify(dataMgmtConfigLocator, times(1)).publish(any());
	}

	/**
	 * Stub the transaction template to run the callback and record a rollback when it throws.
	 */
	private void stubTransaction() {
		when(oracleTransactionTemplate.execute(any())).thenAnswer(invocation -> {
			try {
				return ((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(null);
			} catch (RuntimeException e) {
				rolledBack = true;
				throw e;
			}
		});
	}

	/**
	 * Create the AWS DB row, whose USERNAME and PASSWORD must be ignored.
	 *
	 * @return A new AWS account as read from the DB.
	 */
	private HpcIntegratedSystemAccount awsRow() {
		return account(HpcIntegratedSystem.AWS, "db-aws-user", null, AWS_CLASSIFIER);
	}

	/**
	 * Create a system account.
	 *
	 * @param system     The integrated system.
	 * @param username   The username.
	 * @param password   The password.
	 * @param classifier The classifier property value (may be null).
	 * @return A new system account.
	 */
	private HpcIntegratedSystemAccount account(HpcIntegratedSystem system, String username, String password,
			String classifier) {
		HpcIntegratedSystemAccount account = new HpcIntegratedSystemAccount();
		account.setIntegratedSystem(system);
		account.setUsername(username);
		account.setPassword(password);
		HpcIntegratedSystemAccountProperty property = new HpcIntegratedSystemAccountProperty();
		property.setName("classifier");
		property.setValue(classifier);
		account.getProperties().add(property);
		return account;
	}

	/**
	 * Verify that the system accounts were never written to the DB.
	 *
	 * @throws HpcException never (declared by the verified methods).
	 */
	private void verifyNoDBWrites() throws HpcException {
		verify(systemAccountDAO, never()).update(any(), any(), any());
		verify(systemAccountDAO, never()).upsert(any(), any(), any());
	}
}
