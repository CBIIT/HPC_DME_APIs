/**
 * HpcSecretsLoaderTest.java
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import gov.nih.nci.hpc.dao.HpcOracleConnectionDAO;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.model.HpcSecretField;
import gov.nih.nci.hpc.domain.model.HpcSystemSecret;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.integration.HpcLdapAuthenticationProxy;
import gov.nih.nci.hpc.integration.HpcSecretsProxy;

/**
 * Unit tests for {@link HpcSecretsLoader}.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
@ExtendWith(MockitoExtension.class)
public class HpcSecretsLoaderTest {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// Fake secret values used in the tests (with characters that must be passed verbatim).
	private static final String ORACLE_USERNAME = "test-oracle-user";
	private static final String ORACLE_PASSWORD = " test-oracle-pass$\"";
	private static final String ORACLE_KEY = "0123456789abcdef";
	private static final String LDAP_USERNAME = "test-ldap-user";
	private static final String LDAP_PASSWORD = "test-ldap-pass ";
	private static final String JWT_KEY = "dGVzdC1qd3Qta2V5LXRlc3Qtand0LWtleS10ZXN0LWp3dA==";

	// The expected field lists per system.
	private static final List<HpcSecretField> ORACLE_FIELDS = List.of(HpcSecretField.USERNAME,
			HpcSecretField.PASSWORD, HpcSecretField.KEY);
	private static final List<HpcSecretField> LDAP_FIELDS = List.of(HpcSecretField.USERNAME,
			HpcSecretField.PASSWORD);
	private static final List<HpcSecretField> JWT_FIELDS = List.of(HpcSecretField.KEY);

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The mocked secrets store proxy.
	@Mock
	private HpcSecretsProxy secretsProxy = null;

	// The mocked Oracle connection DAO.
	@Mock
	private HpcOracleConnectionDAO oracleConnectionDAO = null;

	// The mocked LDAP authentication proxy.
	@Mock
	private HpcLdapAuthenticationProxy ldapAuthenticationProxy = null;

	// The loader under test.
	@InjectMocks
	private HpcSecretsLoader secretsLoader = null;

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/**
	 * Stub the three secrets.
	 *
	 * @throws HpcException never (declared by the stubbed method).
	 */
	@BeforeEach
	public void setUp() throws HpcException {
		lenient().when(secretsProxy.getSecret(HpcIntegratedSystem.ORACLE, ORACLE_FIELDS))
				.thenReturn(secret(HpcIntegratedSystem.ORACLE, ORACLE_USERNAME, ORACLE_PASSWORD, ORACLE_KEY));
		lenient().when(secretsProxy.getSecret(HpcIntegratedSystem.LDAP, LDAP_FIELDS))
				.thenReturn(secret(HpcIntegratedSystem.LDAP, LDAP_USERNAME, LDAP_PASSWORD, null));
		lenient().when(secretsProxy.getSecret(HpcIntegratedSystem.JWT, JWT_FIELDS))
				.thenReturn(secret(HpcIntegratedSystem.JWT, null, null, JWT_KEY));
	}

	/**
	 * Load reads exactly the required fields of each system before applying any, then passes the
	 * values verbatim to the Oracle connection, the LDAP proxy and the JWT key.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testLoad() throws HpcException {
		secretsLoader.load();

		InOrder order = inOrder(secretsProxy, oracleConnectionDAO, ldapAuthenticationProxy);
		order.verify(secretsProxy).getSecret(HpcIntegratedSystem.ORACLE, ORACLE_FIELDS);
		order.verify(secretsProxy).getSecret(HpcIntegratedSystem.LDAP, LDAP_FIELDS);
		order.verify(secretsProxy).getSecret(HpcIntegratedSystem.JWT, JWT_FIELDS);
		order.verify(oracleConnectionDAO).connect(ORACLE_USERNAME, ORACLE_PASSWORD, ORACLE_KEY);
		order.verify(ldapAuthenticationProxy).setServiceAccountCredentials(LDAP_USERNAME, LDAP_PASSWORD);
		assertEquals(JWT_KEY, secretsLoader.getJwtSigningKey());
	}

	/**
	 * The JWT key can't be read before the secrets are loaded.
	 */
	@Test
	public void testJwtSigningKeyNotLoaded() {
		HpcException e = assertThrows(HpcException.class, () -> secretsLoader.getJwtSigningKey());
		assertEquals(HpcErrorType.UNEXPECTED_ERROR, e.getErrorType());
	}

	/**
	 * A JWT secret read error fails the load before anything is applied.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testJwtReadFailure() throws HpcException {
		assertReadFailureAppliesNothing(HpcIntegratedSystem.JWT, JWT_FIELDS);
	}

	/**
	 * An LDAP secret read error fails the load before anything is applied.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testLdapReadFailure() throws HpcException {
		assertReadFailureAppliesNothing(HpcIntegratedSystem.LDAP, LDAP_FIELDS);
	}

	/**
	 * An Oracle connection failure propagates, and the LDAP credentials and JWT key are not applied.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testOracleConnectFailure() throws HpcException {
		HpcException failure = new HpcException(
				"Failed to connect to the Oracle DB with the credentials from the secrets store",
				HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE);
		doThrow(failure).when(oracleConnectionDAO).connect(ORACLE_USERNAME, ORACLE_PASSWORD, ORACLE_KEY);

		assertSame(failure, assertThrows(HpcException.class, () -> secretsLoader.load()));
		verify(ldapAuthenticationProxy, never()).setServiceAccountCredentials(anyString(), anyString());
		assertThrows(HpcException.class, () -> secretsLoader.getJwtSigningKey());
	}

	/**
	 * A JWT key shorter than 256 bits fails the load before anything is applied.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testJwtKeyTooShort() throws HpcException {
		assertInvalidJwtKeyAppliesNothing("YWJj");
	}

	/**
	 * A JWT key that is not Base64 fails the load before anything is applied.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testJwtKeyNotBase64() throws HpcException {
		assertInvalidJwtKeyAppliesNothing("not-base64-#key!-not-base64-#key!-not-base64");
	}

	/**
	 * A second load is rejected, without reading the secrets again, and no message has a secret
	 * value.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testLoadCalledTwice() throws HpcException {
		secretsLoader.load();

		HpcException e = assertThrows(HpcException.class, () -> secretsLoader.load());

		assertEquals(HpcErrorType.UNEXPECTED_ERROR, e.getErrorType());
		assertNoSecretValue(e.getMessage());
		verify(secretsProxy).getSecret(HpcIntegratedSystem.ORACLE, ORACLE_FIELDS);
		verify(oracleConnectionDAO).connect(ORACLE_USERNAME, ORACLE_PASSWORD, ORACLE_KEY);
	}

	/**
	 * A load after a failed load is rejected with a message that says a restart is needed (not that
	 * the secrets were loaded), without reading the secrets again.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testLoadRetryAfterFailure() throws HpcException {
		doThrow(new HpcException("Failed to connect to the Oracle DB with the credentials from the secrets store",
				HpcErrorType.DATABASE_ERROR)).when(oracleConnectionDAO)
				.connect(ORACLE_USERNAME, ORACLE_PASSWORD, ORACLE_KEY);
		assertThrows(HpcException.class, () -> secretsLoader.load());

		HpcException e = assertThrows(HpcException.class, () -> secretsLoader.load());

		assertEquals(HpcErrorType.UNEXPECTED_ERROR, e.getErrorType());
		assertTrue(e.getMessage().contains("succeeded or failed"));
		assertTrue(e.getMessage().contains("restart the application"));
		verify(secretsProxy).getSecret(HpcIntegratedSystem.ORACLE, ORACLE_FIELDS);
		verify(oracleConnectionDAO).connect(ORACLE_USERNAME, ORACLE_PASSWORD, ORACLE_KEY);
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Assert that a read error of a system's secret fails the load with that error and nothing is
	 * applied.
	 *
	 * @param system The integrated system whose secret read fails.
	 * @param fields The fields requested for the system.
	 * @throws HpcException never (declared by the stubbed method).
	 */
	private void assertReadFailureAppliesNothing(HpcIntegratedSystem system, List<HpcSecretField> fields)
			throws HpcException {
		HpcException failure = new HpcException("Secret DEV/" + system.value() + " for system "
				+ system.value() + " was not found in the secrets store", HpcErrorType.SPRING_CONFIGURATION_ERROR);
		when(secretsProxy.getSecret(system, fields)).thenThrow(failure);

		HpcException e = assertThrows(HpcException.class, () -> secretsLoader.load());

		assertSame(failure, e);
		assertNoSecretValue(e.getMessage());
		verify(oracleConnectionDAO, never()).connect(anyString(), anyString(), anyString());
		verify(ldapAuthenticationProxy, never()).setServiceAccountCredentials(anyString(), anyString());
		assertThrows(HpcException.class, () -> secretsLoader.getJwtSigningKey());
	}

	/**
	 * Assert that an invalid JWT key fails the load with a configuration error that does not contain
	 * the key, and nothing is applied.
	 *
	 * @param key The invalid JWT key.
	 * @throws HpcException never (declared by the stubbed method).
	 */
	private void assertInvalidJwtKeyAppliesNothing(String key) throws HpcException {
		when(secretsProxy.getSecret(HpcIntegratedSystem.JWT, JWT_FIELDS))
				.thenReturn(secret(HpcIntegratedSystem.JWT, null, null, key));

		HpcException e = assertThrows(HpcException.class, () -> secretsLoader.load());

		assertEquals(HpcErrorType.SPRING_CONFIGURATION_ERROR, e.getErrorType());
		assertNull(e.getCause());
		assertFalse(e.getMessage().contains(key), e.getMessage());
		verify(oracleConnectionDAO, never()).connect(anyString(), anyString(), anyString());
		verify(ldapAuthenticationProxy, never()).setServiceAccountCredentials(anyString(), anyString());
		assertThrows(HpcException.class, () -> secretsLoader.getJwtSigningKey());
	}

	/**
	 * Assert that a message contains none of the fake secret values.
	 *
	 * @param message The message.
	 */
	private void assertNoSecretValue(String message) {
		for (String value : List.of(ORACLE_PASSWORD.trim(), ORACLE_KEY, LDAP_PASSWORD.trim(), JWT_KEY)) {
			assertFalse(message.contains(value), message);
		}
	}

	/**
	 * Build a system secret.
	 *
	 * @param system   The integrated system.
	 * @param username The username (or null).
	 * @param password The password (or null).
	 * @param key      The key (or null).
	 * @return The system secret.
	 */
	private HpcSystemSecret secret(HpcIntegratedSystem system, String username, String password, String key) {
		HpcSystemSecret secret = new HpcSystemSecret();
		secret.setIntegratedSystem(system);
		secret.setUsername(username);
		secret.setPassword(password);
		secret.setKey(key);
		return secret;
	}
}
