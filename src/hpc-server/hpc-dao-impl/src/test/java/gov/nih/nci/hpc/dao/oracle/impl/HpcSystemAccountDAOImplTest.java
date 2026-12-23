/**
 * HpcSystemAccountDAOImplTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.oracle.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccount;

/**
 * Unit tests for system account credential mapping and AWS metadata updates.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
@ExtendWith(MockitoExtension.class)
public class HpcSystemAccountDAOImplTest {
	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The mocked encryptor.
	@Mock
	private HpcEncryptor encryptor = null;

	// The mocked result set row.
	@Mock
	private ResultSet resultSet = null;

	// The mocked Oracle JDBC template.
	@Mock
	private JdbcTemplate jdbcTemplate = null;

	// The DAO under test.
	private HpcSystemAccountDAOImpl systemAccountDAO = null;

	// The row mapper under test.
	private RowMapper<HpcIntegratedSystemAccount> rowMapper = null;

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/**
	 * Create the DAO (private Spring constructor) with the mocked encryptor and get its row mapper.
	 *
	 * @throws Exception If the DAO can't be created by reflection.
	 */
	@BeforeEach
	@SuppressWarnings("unchecked")
	public void setUp() throws Exception {
		Constructor<HpcSystemAccountDAOImpl> constructor = HpcSystemAccountDAOImpl.class.getDeclaredConstructor();
		constructor.setAccessible(true);
		systemAccountDAO = constructor.newInstance();
		systemAccountDAO.encryptor = encryptor;
		Field jdbcTemplateField = HpcSystemAccountDAOImpl.class.getDeclaredField("jdbcTemplate");
		jdbcTemplateField.setAccessible(true);
		jdbcTemplateField.set(systemAccountDAO, jdbcTemplate);

		Field rowMapperField = HpcSystemAccountDAOImpl.class.getDeclaredField("rowMapper");
		rowMapperField.setAccessible(true);
		rowMapper = (RowMapper<HpcIntegratedSystemAccount>) rowMapperField.get(systemAccountDAO);

	}

	/**
	 * A NULL PASSWORD maps to a null password without a decrypt call.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testNullPassword() throws Exception {
		stubAccountRow(HpcIntegratedSystem.TRINO);
		when(resultSet.getString("USERNAME")).thenReturn("test-user");
		when(resultSet.getBytes("PASSWORD")).thenReturn(null);

		HpcIntegratedSystemAccount account = rowMapper.mapRow(resultSet, 0);

		assertNull(account.getPassword());
		assertEquals("test-user", account.getUsername());
		assertEquals(HpcIntegratedSystem.TRINO, account.getIntegratedSystem());
		assertEquals("test-classifier", account.getProperties().get(0).getValue());
		verify(encryptor, never()).decrypt(any());
	}

	/**
	 * An empty PASSWORD maps to a null password without a decrypt call.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testEmptyPassword() throws Exception {
		stubAccountRow(HpcIntegratedSystem.TRINO);
		when(resultSet.getString("USERNAME")).thenReturn("test-user");
		when(resultSet.getBytes("PASSWORD")).thenReturn(new byte[0]);

		HpcIntegratedSystemAccount account = rowMapper.mapRow(resultSet, 0);

		assertNull(account.getPassword());
		verify(encryptor, never()).decrypt(any());
	}

	/**
	 * A non-empty legacy AWS password and username are ignored without a decrypt attempt.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testAwsCredentialsAreNotReadOrDecrypted() throws Exception {
		stubAccountRow(HpcIntegratedSystem.AWS);
		HpcIntegratedSystemAccount account = rowMapper.mapRow(resultSet, 0);

		assertEquals(HpcIntegratedSystem.AWS, account.getIntegratedSystem());
		assertNull(account.getUsername());
		assertNull(account.getPassword());
		verify(resultSet, never()).getString("USERNAME");
		verify(resultSet, never()).getBytes("PASSWORD");
		verify(encryptor, never()).decrypt(any());
	}

	/**
	 * A non-empty PASSWORD is decrypted.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testEncryptedPassword() throws Exception {
		stubAccountRow(HpcIntegratedSystem.TRINO);
		when(resultSet.getString("USERNAME")).thenReturn("test-user");
		byte[] encrypted = new byte[] { 1, 2, 3 };
		when(resultSet.getBytes("PASSWORD")).thenReturn(encrypted);
		when(encryptor.decrypt(encrypted)).thenReturn("test-pass");

		HpcIntegratedSystemAccount account = rowMapper.mapRow(resultSet, 0);

		assertEquals("test-pass", account.getPassword());
	}

	/**
	 * Stub the row's system and classifier for row-mapper tests.
	 *
	 * @param system The integrated system in the row.
	 * @throws SQLException if the mocked result set rejects a stub.
	 */
	private void stubAccountRow(HpcIntegratedSystem system) throws SQLException {
		when(resultSet.getString("SYSTEM")).thenReturn(system.value());
		when(resultSet.getString("CLASSIFIER")).thenReturn("test-classifier");
	}

	/**
	 * Updating an AWS account changes metadata without reading or replacing legacy credentials.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testAwsUpdatePreservesLegacyCredentials() throws Exception {
		HpcIntegratedSystemAccount account = new HpcIntegratedSystemAccount();
		account.setIntegratedSystem(HpcIntegratedSystem.AWS);
		account.setUsername("new-access-key");
		account.setPassword("new-secret-key");

		systemAccountDAO.update(account, HpcDataTransferType.S_3, "new-classifier");

		verify(jdbcTemplate).update(
				"update HPC_SYSTEM_ACCOUNT set DATA_TRANSFER_TYPE = ?, CLASSIFIER = ? where SYSTEM = ?",
				HpcDataTransferType.S_3.value(), "new-classifier", HpcIntegratedSystem.AWS.value());
		verify(encryptor, never()).encrypt(any());
	}
}
