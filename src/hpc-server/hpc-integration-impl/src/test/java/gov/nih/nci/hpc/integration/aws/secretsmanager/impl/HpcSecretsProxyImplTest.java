/**
 * HpcSecretsProxyImplTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.integration.aws.secretsmanager.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.model.HpcSecretField;
import gov.nih.nci.hpc.domain.model.HpcSystemSecret;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccount;
import gov.nih.nci.hpc.exception.HpcException;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueResponse;
import software.amazon.awssdk.services.secretsmanager.model.ResourceNotFoundException;
import software.amazon.awssdk.services.secretsmanager.model.SecretsManagerException;

/**
 * Unit tests for {@link HpcSecretsProxyImpl}.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
@ExtendWith(MockitoExtension.class)
public class HpcSecretsProxyImplTest {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// Fake credentials used in the tests.
	private static final String USERNAME = "test-user";
	private static final String PASSWORD = "test-pass";
	private static final String VALID_SECRET = "{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD
			+ "\"}";

	// The environment prefix used in the tests.
	private static final String PREFIX = "DEV";

	// A fake key used in the tests.
	private static final String KEY = "test-key-0123456";

	// The field lists of the secrets read at startup.
	private static final List<HpcSecretField> ORACLE_FIELDS = List.of(HpcSecretField.USERNAME,
			HpcSecretField.PASSWORD, HpcSecretField.KEY);
	private static final List<HpcSecretField> CREDENTIALS_FIELDS = List.of(HpcSecretField.USERNAME,
			HpcSecretField.PASSWORD);
	private static final List<HpcSecretField> KEY_FIELDS = List.of(HpcSecretField.KEY);

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The mocked AWS Secrets Manager client.
	@Mock
	private SecretsManagerClient secretsManagerClient = null;

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/**
	 * A valid AWS secret is returned verbatim, with the integrated system set, from the secret named
	 * &lt;prefix&gt;/AWS.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testValidAwsSecret() throws HpcException {
		stubSecret(VALID_SECRET);

		HpcIntegratedSystemAccount account = newProxy(PREFIX)
				.getSystemAccountCredentials(HpcIntegratedSystem.AWS);

		assertEquals(USERNAME, account.getUsername());
		assertEquals(PASSWORD, account.getPassword());
		assertEquals(HpcIntegratedSystem.AWS, account.getIntegratedSystem());
		assertEquals("DEV/AWS", requestedSecretName());
	}

	/**
	 * A valid Trino secret is read from the secret named &lt;prefix&gt;/TRINO.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testValidTrinoSecret() throws HpcException {
		stubSecret(VALID_SECRET);

		HpcIntegratedSystemAccount account = newProxy(PREFIX)
				.getSystemAccountCredentials(HpcIntegratedSystem.TRINO);

		assertEquals(USERNAME, account.getUsername());
		assertEquals(PASSWORD, account.getPassword());
		assertEquals(HpcIntegratedSystem.TRINO, account.getIntegratedSystem());
		assertEquals("DEV/TRINO", requestedSecretName());
	}

	/**
	 * Values are returned verbatim, including special characters and surrounding spaces.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testValuesReturnedVerbatim() throws HpcException {
		stubSecret("{\"username\":\" u s\",\"password\":\"p\\\"/=+ \"}");

		HpcIntegratedSystemAccount account = newProxy(PREFIX)
				.getSystemAccountCredentials(HpcIntegratedSystem.AWS);

		assertEquals(" u s", account.getUsername());
		assertEquals("p\"/=+ ", account.getPassword());
	}

	/**
	 * The old AWS secret format (AccessKeyId / SecretAccessKey) is rejected.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testOldAwsFormatRejected() throws HpcException {
		stubSecret("{\"AccessKeyId\":\"test-key-id\",\"SecretAccessKey\":\"test-secret-key\"}");

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertTrue(e.getMessage().contains("has 2 unexpected key(s)"));
		assertFalse(e.getMessage().contains("AccessKeyId"));
		assertFalse(e.getMessage().contains("test-key-id"));
		assertFalse(e.getMessage().contains("test-secret-key"));
	}

	/**
	 * The old Trino secret format (hpc.dao.trino.username / hpc.dao.trino.password) is rejected.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testOldTrinoFormatRejected() throws HpcException {
		stubSecret("{\"hpc.dao.trino.username\":\"" + USERNAME + "\",\"hpc.dao.trino.password\":\"" + PASSWORD
				+ "\"}");

		HpcException e = assertConfigurationError(HpcIntegratedSystem.TRINO, "DEV/TRINO");
		assertTrue(e.getMessage().contains("has 2 unexpected key(s)"));
		assertFalse(e.getMessage().contains("hpc.dao.trino."));
	}

	/**
	 * An extra key (e.g. a non-secret configuration value) is rejected and counted, but not named, in
	 * the message (a mis-provisioned key may itself be a secret).
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testExtraKeyRejected() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD
				+ "\",\"host\":\"test-host\"}");

		HpcException e = assertConfigurationError(HpcIntegratedSystem.TRINO, "DEV/TRINO");
		assertTrue(e.getMessage().contains("has 1 unexpected key(s)"));
		assertFalse(e.getMessage().contains("host"));
	}

	/**
	 * An extra key whose name is itself a secret (e.g. a password pasted as a key) is not echoed in
	 * the message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testSecretLookingExtraKeyNotEchoed() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD + "\",\"" + PASSWORD
				+ "-copy\":\"x\"}");

		HpcException e = assertConfigurationError(HpcIntegratedSystem.TRINO, "DEV/TRINO");
		assertTrue(e.getMessage().contains("has 1 unexpected key(s)"));
		assertFalse(e.getMessage().contains(PASSWORD));
	}

	/**
	 * A missing username is rejected and the key is named in the message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testMissingUsernameRejected() throws HpcException {
		stubSecret("{\"password\":\"" + PASSWORD + "\"}");

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertTrue(e.getMessage().contains("is missing key: username"));
	}

	/**
	 * An empty password is rejected and the key is named in the message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testEmptyPasswordRejected() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":\"\"}");

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertTrue(e.getMessage().contains("has an empty value for key: password"));
	}

	/**
	 * A blank (whitespace-only) username is rejected and the key is named in the message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testBlankUsernameRejected() throws HpcException {
		stubSecret("{\"username\":\" \\t \",\"password\":\"" + PASSWORD + "\"}");

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertTrue(e.getMessage().contains("has a blank value for key: username"));
	}

	/**
	 * The bundled properties' "&lt; Configure Me &gt;" placeholder (also with surrounding spaces) is
	 * rejected and the key is named in the message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testPlaceholderPasswordRejected() throws HpcException {
		for (String placeholder : new String[] {"< Configure Me >", " < Configure Me > "}) {
			stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":\"" + placeholder + "\"}");

			HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
			assertTrue(e.getMessage().contains("has the placeholder value < Configure Me > for key: password"));
		}
	}

	/**
	 * A non-string password is rejected without its value in the message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testNonStringPasswordRejected() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":12345}");

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertTrue(e.getMessage().contains("has a non-string value for key: password"));
		assertFalse(e.getMessage().contains("12345"));
	}

	/**
	 * Invalid JSON is rejected without the parser message (which may contain the value).
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testInvalidJsonRejected() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD);

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertTrue(e.getMessage().contains("not valid JSON"));
	}

	/**
	 * A duplicate key is rejected as invalid JSON.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testDuplicateKeyRejected() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD
				+ "\",\"password\":\"other-pass\"}");

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertFalse(e.getMessage().contains("other-pass"));
	}

	/**
	 * A JSON value that is not an object is rejected.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testNonObjectRejected() throws HpcException {
		stubSecret("[\"" + USERNAME + "\",\"" + PASSWORD + "\"]");

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertTrue(e.getMessage().contains("not a JSON object"));
	}

	/**
	 * A binary-only secret (no secret string) is rejected.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testBinarySecretRejected() throws HpcException {
		when(secretsManagerClient.getSecretValue(any(GetSecretValueRequest.class)))
				.thenReturn(GetSecretValueResponse.builder().secretBinary(SdkBytes.fromUtf8String(VALID_SECRET))
						.build());

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertTrue(e.getMessage().contains("no secret string"));
	}

	/**
	 * A missing secret is reported without the SDK message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testSecretNotFound() throws HpcException {
		when(secretsManagerClient.getSecretValue(any(GetSecretValueRequest.class)))
				.thenThrow(ResourceNotFoundException.builder().message("sdk-not-found-text").build());

		HpcException e = assertConfigurationError(HpcIntegratedSystem.TRINO, "DEV/TRINO");
		assertTrue(e.getMessage().contains("not found"));
		assertFalse(e.getMessage().contains("sdk-not-found-text"));
	}

	/**
	 * Access denied is reported with the error code only, without the SDK message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testAccessDenied() throws HpcException {
		when(secretsManagerClient.getSecretValue(any(GetSecretValueRequest.class)))
				.thenThrow(SecretsManagerException.builder().message("sdk-denied-text")
						.awsErrorDetails(AwsErrorDetails.builder().errorCode("AccessDeniedException").build())
						.build());

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertTrue(e.getMessage().contains("AccessDeniedException"));
		assertFalse(e.getMessage().contains("sdk-denied-text"));
	}

	/**
	 * A client-side failure (secrets store unreachable, or the host's AWS credentials can't be
	 * loaded) is reported naming both causes, without the SDK message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testUnreachable() throws HpcException {
		when(secretsManagerClient.getSecretValue(any(GetSecretValueRequest.class)))
				.thenThrow(SdkClientException.builder().message("sdk-unreachable-text").build());

		HpcException e = assertConfigurationError(HpcIntegratedSystem.AWS, "DEV/AWS");
		assertTrue(e.getMessage().contains("unreachable"));
		assertTrue(e.getMessage().contains("AWS credentials could not be loaded"));
		assertFalse(e.getMessage().contains("sdk-unreachable-text"));
	}

	/**
	 * Destroying the proxy closes the secrets store client, once.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testDestroyClosesClient() throws HpcException {
		HpcSecretsProxyImpl secretsProxy = newProxy(PREFIX);

		secretsProxy.destroy();
		secretsProxy.destroy();

		verify(secretsManagerClient, times(1)).close();
	}

	/**
	 * A null system is rejected as invalid input, without calling the secrets store.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testNullSystem() throws HpcException {
		HpcSecretsProxyImpl proxy = newProxy(PREFIX);

		assertEquals(HpcErrorType.INVALID_REQUEST_INPUT,
				assertThrows(HpcException.class, () -> proxy.getSystemAccountCredentials(null)).getErrorType());
		assertEquals(HpcErrorType.INVALID_REQUEST_INPUT,
				assertThrows(HpcException.class, () -> proxy.getSystemAccountCredentials(null, "app1"))
						.getErrorType());
		verify(secretsManagerClient, never()).getSecretValue(any(GetSecretValueRequest.class));
	}

	/**
	 * A blank discriminator, or one with a '/' or a character not allowed in a secret name (e.g. a
	 * space), is rejected as invalid input.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testInvalidDiscriminator() throws HpcException {
		HpcSecretsProxyImpl proxy = newProxy(PREFIX);

		for (String discriminator : new String[] { null, "", " ", "a/b", "app 1", " app1", "app#1" }) {
			HpcException e = assertThrows(HpcException.class,
					() -> proxy.getSystemAccountCredentials(HpcIntegratedSystem.GLOBUS, discriminator));
			assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, e.getErrorType());
		}
		verify(secretsManagerClient, never()).getSecretValue(any(GetSecretValueRequest.class));
	}

	/**
	 * A blank environment prefix, one with a '/' or a character not allowed in a secret name (e.g. the
	 * bundled placeholder) fails the proxy creation, naming the property.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testInvalidPrefix() throws HpcException {
		for (String prefix : new String[] { null, "", " ", "DEV/X", "< Configure Me >", "DEV X" }) {
			HpcException e = assertThrows(HpcException.class, () -> newProxy(prefix));
			assertEquals(HpcErrorType.SPRING_CONFIGURATION_ERROR, e.getErrorType());
			assertTrue(e.getMessage().contains("hpc.integration.secrets.environmentPrefix"));
		}
		stubSecret(VALID_SECRET);
		newProxy("dev_1+=.@-").getSystemAccountCredentials(HpcIntegratedSystem.AWS);
		assertEquals("dev_1+=.@-/AWS", requestedSecretName());
	}

	/**
	 * Whitespace around the environment prefix (e.g. a trailing space in the properties file) is
	 * removed from the secret name.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testPrefixTrimmed() throws HpcException {
		stubSecret(VALID_SECRET);

		newProxy(" DEV ").getSystemAccountCredentials(HpcIntegratedSystem.AWS);

		assertEquals("DEV/AWS", requestedSecretName());
	}

	/**
	 * Proxies with different prefixes request different secrets; proxies with the same prefix
	 * request the same secret.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testPrefixIsolation() throws HpcException {
		stubSecret(VALID_SECRET);

		newProxy("DEV").getSystemAccountCredentials(HpcIntegratedSystem.AWS);
		newProxy("DEVX").getSystemAccountCredentials(HpcIntegratedSystem.AWS);
		newProxy("DEV").getSystemAccountCredentials(HpcIntegratedSystem.AWS);

		ArgumentCaptor<GetSecretValueRequest> captor = ArgumentCaptor.forClass(GetSecretValueRequest.class);
		verify(secretsManagerClient, times(3)).getSecretValue(captor.capture());
		assertEquals("DEV/AWS", captor.getAllValues().get(0).secretId());
		assertEquals("DEVX/AWS", captor.getAllValues().get(1).secretId());
		assertEquals("DEV/AWS", captor.getAllValues().get(2).secretId());
	}

	/**
	 * The discriminator overload requests &lt;prefix&gt;/&lt;system&gt;/&lt;discriminator&gt;.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testDiscriminatorName() throws HpcException {
		stubSecret(VALID_SECRET);

		HpcIntegratedSystemAccount account = newProxy(PREFIX)
				.getSystemAccountCredentials(HpcIntegratedSystem.GLOBUS, "app1");

		assertEquals("DEV/GLOBUS/app1", requestedSecretName());
		assertEquals(HpcIntegratedSystem.GLOBUS, account.getIntegratedSystem());
	}

	/**
	 * A valid Oracle secret (username, password and key) is returned verbatim, with the integrated
	 * system set, from the secret named &lt;prefix&gt;/ORACLE.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testValidOracleSecret() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":\" " + PASSWORD + "\",\"key\":\"" + KEY
				+ "\"}");

		HpcSystemSecret secret = newProxy(PREFIX).getSecret(HpcIntegratedSystem.ORACLE, ORACLE_FIELDS);

		assertEquals(HpcIntegratedSystem.ORACLE, secret.getIntegratedSystem());
		assertEquals(USERNAME, secret.getUsername());
		assertEquals(" " + PASSWORD, secret.getPassword());
		assertEquals(KEY, secret.getKey());
		assertEquals("DEV/ORACLE", requestedSecretName());
	}

	/**
	 * A valid JWT secret (key only) is read from the secret named &lt;prefix&gt;/JWT, and the fields
	 * not requested are null.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testValidJwtSecret() throws HpcException {
		stubSecret("{\"key\":\"" + KEY + "\"}");

		HpcSystemSecret secret = newProxy(PREFIX).getSecret(HpcIntegratedSystem.JWT, KEY_FIELDS);

		assertEquals(HpcIntegratedSystem.JWT, secret.getIntegratedSystem());
		assertEquals(KEY, secret.getKey());
		assertNull(secret.getUsername());
		assertNull(secret.getPassword());
		assertEquals("DEV/JWT", requestedSecretName());
	}

	/**
	 * A valid LDAP secret (username and password) is read from the secret named &lt;prefix&gt;/LDAP.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testValidLdapSecret() throws HpcException {
		stubSecret(VALID_SECRET);

		HpcSystemSecret secret = newProxy(PREFIX).getSecret(HpcIntegratedSystem.LDAP, CREDENTIALS_FIELDS);

		assertEquals(USERNAME, secret.getUsername());
		assertEquals(PASSWORD, secret.getPassword());
		assertNull(secret.getKey());
		assertEquals("DEV/LDAP", requestedSecretName());
	}

	/**
	 * An LDAP secret with a key it doesn't use is rejected; the key is counted, not named.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testLdapSecretWithKeyRejected() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD + "\",\"key\":\"" + KEY
				+ "\"}");

		HpcException e = assertGetSecretError(HpcIntegratedSystem.LDAP, CREDENTIALS_FIELDS, "DEV/LDAP");
		assertTrue(e.getMessage().contains("has 1 unexpected key(s); only the keys username and password are allowed"),
				e.getMessage());
	}

	/**
	 * A JWT secret with a username it doesn't use is rejected, with the single allowed key named.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testJwtSecretWithUsernameRejected() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"key\":\"" + KEY + "\"}");

		HpcException e = assertGetSecretError(HpcIntegratedSystem.JWT, KEY_FIELDS, "DEV/JWT");
		assertTrue(e.getMessage().contains("has 1 unexpected key(s); only the key key is allowed"), e.getMessage());
	}

	/**
	 * AWS and Trino secrets with a key are rejected, with the 2256 message.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testAwsAndTrinoSecretWithKeyRejected() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD + "\",\"key\":\"" + KEY
				+ "\"}");

		for (HpcIntegratedSystem system : new HpcIntegratedSystem[] { HpcIntegratedSystem.AWS,
				HpcIntegratedSystem.TRINO }) {
			HpcException e = assertConfigurationError(system, "DEV/" + system.value());
			assertTrue(e.getMessage().contains("has 1 unexpected key(s); only the keys username and password are allowed"),
					e.getMessage());
			assertFalse(e.getMessage().contains(KEY), e.getMessage());
		}
	}

	/**
	 * An Oracle secret with a missing or empty key is rejected, naming the key.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testOracleSecretWithMissingOrEmptyKeyRejected() throws HpcException {
		for (String secretString : new String[] {
				"{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD + "\"}",
				"{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD + "\",\"key\":\"\"}",
				"{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD + "\",\"key\":16}" }) {
			stubSecret(secretString);
			HpcException e = assertGetSecretError(HpcIntegratedSystem.ORACLE, ORACLE_FIELDS, "DEV/ORACLE");
			assertTrue(e.getMessage().contains("key: key"), e.getMessage());
		}
	}

	/**
	 * An extra field named like a secret value (a key pasted as a field name) is counted, not echoed.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testOracleSecretExtraFieldNotEchoed() throws HpcException {
		stubSecret("{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD + "\",\"key\":\"" + KEY
				+ "\",\"" + KEY + "-copy\":\"x\"}");

		HpcException e = assertGetSecretError(HpcIntegratedSystem.ORACLE, ORACLE_FIELDS, "DEV/ORACLE");
		assertTrue(e.getMessage().contains("has 1 unexpected key(s); only the keys username, password and key are allowed"),
				e.getMessage());
	}

	/**
	 * A null system, or a null, empty, null-holding or duplicate field list is rejected as invalid
	 * input, without calling the secrets store.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testGetSecretInvalidInput() throws HpcException {
		HpcSecretsProxyImpl proxy = newProxy(PREFIX);

		assertEquals(HpcErrorType.INVALID_REQUEST_INPUT,
				assertThrows(HpcException.class, () -> proxy.getSecret(null, KEY_FIELDS)).getErrorType());
		for (List<HpcSecretField> fields : Arrays.asList(null, List.<HpcSecretField>of(),
				Arrays.asList(HpcSecretField.KEY, null),
				List.of(HpcSecretField.USERNAME, HpcSecretField.PASSWORD, HpcSecretField.USERNAME))) {
			assertEquals(HpcErrorType.INVALID_REQUEST_INPUT,
					assertThrows(HpcException.class, () -> proxy.getSecret(HpcIntegratedSystem.JWT, fields))
							.getErrorType());
		}
		verify(secretsManagerClient, never()).getSecretValue(any(GetSecretValueRequest.class));
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Create a proxy with the mocked secrets store client.
	 *
	 * @param prefix The environment prefix.
	 * @return The proxy.
	 * @throws HpcException If the prefix is invalid.
	 */
	private HpcSecretsProxyImpl newProxy(String prefix) throws HpcException {
		return new HpcSecretsProxyImpl(prefix, secretsManagerClient);
	}

	/**
	 * Stub the secrets store client to return a secret string.
	 *
	 * @param secretString The secret string to return.
	 */
	private void stubSecret(String secretString) {
		when(secretsManagerClient.getSecretValue(any(GetSecretValueRequest.class)))
				.thenReturn(GetSecretValueResponse.builder().secretString(secretString).build());
	}

	/**
	 * Get the secret name of the single request sent to the secrets store.
	 *
	 * @return The requested secret name.
	 */
	private String requestedSecretName() {
		ArgumentCaptor<GetSecretValueRequest> captor = ArgumentCaptor.forClass(GetSecretValueRequest.class);
		verify(secretsManagerClient).getSecretValue(captor.capture());
		return captor.getValue().secretId();
	}

	/**
	 * Assert that reading a system's credentials fails with a configuration error whose message
	 * names the system and secret and contains none of the fake credential values.
	 *
	 * @param system     The integrated system.
	 * @param secretName The expected secret name.
	 * @return The exception.
	 * @throws HpcException If the proxy can't be created.
	 */
	private HpcException assertConfigurationError(HpcIntegratedSystem system, String secretName)
			throws HpcException {
		HpcSecretsProxyImpl proxy = newProxy(PREFIX);
		HpcException e = assertThrows(HpcException.class, () -> proxy.getSystemAccountCredentials(system));
		assertEquals(HpcErrorType.SPRING_CONFIGURATION_ERROR, e.getErrorType());
		assertTrue(e.getMessage().contains(secretName), e.getMessage());
		assertTrue(e.getMessage().contains("system " + system.value()), e.getMessage());
		assertFalse(e.getMessage().contains(USERNAME), e.getMessage());
		assertFalse(e.getMessage().contains(PASSWORD), e.getMessage());
		assertNull(e.getCause());
		return e;
	}

	/**
	 * Assert that reading a system's secret fails with a configuration error whose message names the
	 * system and secret and contains none of the fake values.
	 *
	 * @param system     The integrated system.
	 * @param fields     The requested fields.
	 * @param secretName The expected secret name.
	 * @return The exception.
	 * @throws HpcException If the proxy can't be created.
	 */
	private HpcException assertGetSecretError(HpcIntegratedSystem system, List<HpcSecretField> fields,
			String secretName) throws HpcException {
		HpcSecretsProxyImpl proxy = newProxy(PREFIX);
		HpcException e = assertThrows(HpcException.class, () -> proxy.getSecret(system, fields));
		assertEquals(HpcErrorType.SPRING_CONFIGURATION_ERROR, e.getErrorType());
		assertTrue(e.getMessage().contains(secretName), e.getMessage());
		assertTrue(e.getMessage().contains("system " + system.value()), e.getMessage());
		assertFalse(e.getMessage().contains(USERNAME), e.getMessage());
		assertFalse(e.getMessage().contains(PASSWORD), e.getMessage());
		assertFalse(e.getMessage().contains(KEY), e.getMessage());
		assertNull(e.getCause());
		return e;
	}
}
