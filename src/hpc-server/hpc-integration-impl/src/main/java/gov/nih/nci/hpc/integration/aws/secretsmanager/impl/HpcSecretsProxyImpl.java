/**
 * HpcSecretsProxyImpl.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.integration.aws.secretsmanager.impl;

import java.util.Iterator;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccount;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.integration.HpcSecretsProxy;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueResponse;
import software.amazon.awssdk.services.secretsmanager.model.ResourceNotFoundException;

/**
 * HPC Secrets Proxy Implementation backed by AWS Secrets Manager (AWS SDK v2).
 *
 * <p>Secrets are named <code>&lt;environment prefix&gt;/&lt;integrated system&gt;[/&lt;discriminator&gt;]</code>
 * and hold a JSON object with exactly the keys <code>username</code> and <code>password</code>.
 * Error messages name the system, the secret and, for a missing or invalid value, the key (username
 * or password). They never include a secret value or the name of an unexpected key, which may itself
 * be a secret.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcSecretsProxyImpl implements HpcSecretsProxy, DisposableBean {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// The secret key holding the username.
	static final String USERNAME_KEY = "username";

	// The secret key holding the password.
	static final String PASSWORD_KEY = "password";

	// The separator of the secret name parts.
	private static final String NAME_SEPARATOR = "/";

	// The characters allowed in a secret name part (the environment prefix or a discriminator): the
	// secret name characters except the separator.
	private static final Pattern NAME_PART_PATTERN = Pattern.compile("[A-Za-z0-9_+=.@-]+");

	// The placeholder of unset values in the bundled properties files. A secret copied from an unset
	// property would hold it, and it is a valid 16-byte AES key.
	static final String CONFIGURE_ME_PLACEHOLDER = "< Configure Me >";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The environment prefix of the secret names.
	private String environmentPrefix = null;

	// The AWS Secrets Manager client.
	private SecretsManagerClient secretsManagerClient = null;

	// The AWS credentials provider created by this proxy (null if the client was given). The client
	// doesn't close a provider it was given, so it is closed on destroy.
	private DefaultCredentialsProvider credentialsProvider = null;

	// The JSON mapper used to parse secrets.
	private ObjectMapper objectMapper = new ObjectMapper()
			.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/**
	 * Constructor for Spring Dependency Injection. Builds an AWS Secrets Manager client using the
	 * default AWS credentials provider chain (e.g. the host's IAM role).
	 *
	 * @param environmentPrefix The environment prefix of the secret names (letters, digits, _+=.@-).
	 * @param region            The AWS region of the secrets store.
	 * @throws HpcException If the prefix or region is invalid, or the client can't be built.
	 */
	public HpcSecretsProxyImpl(String environmentPrefix, String region) throws HpcException {
		this.environmentPrefix = validateEnvironmentPrefix(environmentPrefix);
		if (StringUtils.isBlank(region)) {
			throw new HpcException("Invalid secrets store region: blank", HpcErrorType.SPRING_CONFIGURATION_ERROR);
		}
		try {
			credentialsProvider = DefaultCredentialsProvider.builder().build();
			secretsManagerClient = SecretsManagerClient.builder().region(Region.of(region.trim()))
					.credentialsProvider(credentialsProvider).build();
		} catch (SdkException e) {
			throw new HpcException("Failed to create the secrets store client for region: " + region,
					HpcErrorType.SPRING_CONFIGURATION_ERROR, e);
		}
	}

	/**
	 * Constructor with a given AWS Secrets Manager client (used by unit tests).
	 *
	 * @param environmentPrefix    The environment prefix of the secret names (letters, digits, _+=.@-).
	 * @param secretsManagerClient The AWS Secrets Manager client.
	 * @throws HpcException If the prefix is invalid or the client is null.
	 */
	HpcSecretsProxyImpl(String environmentPrefix, SecretsManagerClient secretsManagerClient)
			throws HpcException {
		this.environmentPrefix = validateEnvironmentPrefix(environmentPrefix);
		if (secretsManagerClient == null) {
			throw new HpcException("Null secrets store client", HpcErrorType.SPRING_CONFIGURATION_ERROR);
		}
		this.secretsManagerClient = secretsManagerClient;
	}

	/**
	 * Default Constructor is disabled.
	 *
	 * @throws HpcException Constructor is disabled.
	 */
	@SuppressWarnings("unused")
	private HpcSecretsProxyImpl() throws HpcException {
		throw new HpcException("Default Constructor Disabled", HpcErrorType.SPRING_CONFIGURATION_ERROR);
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	/**
	 * Parse a secret string in the standard format into an integrated system account.
	 *
	 * @param system       The integrated system the secret belongs to.
	 * @param secretName   The secret name (used in error messages).
	 * @param secretString The secret string.
	 * @return A new account with the username, password and integrated system set.
	 * @throws HpcException (SPRING_CONFIGURATION_ERROR) If the secret string isn't a JSON object with
	 *                      exactly non-empty string values for the keys username and password.
	 */
	HpcIntegratedSystemAccount parseCredentials(HpcIntegratedSystem system, String secretName,
			String secretString) throws HpcException {
		if (secretString == null) {
			throw configurationError(system, secretName, "has no secret string");
		}

		JsonNode secret = null;
		try {
			secret = objectMapper.readTree(secretString);
		} catch (JsonProcessingException e) {
			// The parser message may contain part of the secret, so it is not included.
			throw configurationError(system, secretName, "is not valid JSON");
		}
		if (secret == null || !secret.isObject()) {
			throw configurationError(system, secretName, "is not a JSON object");
		}

		int unexpectedKeyCount = 0;
		Iterator<String> keys = secret.fieldNames();
		while (keys.hasNext()) {
			String key = keys.next();
			if (!USERNAME_KEY.equals(key) && !PASSWORD_KEY.equals(key)) {
				unexpectedKeyCount++;
			}
		}
		if (unexpectedKeyCount > 0) {
			// The unexpected key names are not included: a mis-provisioned key may itself be a secret.
			throw configurationError(system, secretName, "has " + unexpectedKeyCount
					+ " unexpected key(s); only the keys username and password are allowed");
		}

		HpcIntegratedSystemAccount account = new HpcIntegratedSystemAccount();
		account.setUsername(getRequiredValue(secret, USERNAME_KEY, system, secretName));
		account.setPassword(getRequiredValue(secret, PASSWORD_KEY, system, secretName));
		account.setIntegratedSystem(system);
		return account;
	}

	// ---------------------------------------------------------------------//
	// HpcSecretsProxy Interface Implementation
	// ---------------------------------------------------------------------//

	@Override
	public HpcIntegratedSystemAccount getSystemAccountCredentials(HpcIntegratedSystem system)
			throws HpcException {
		if (system == null) {
			throw new HpcException("Null integrated system", HpcErrorType.INVALID_REQUEST_INPUT);
		}
		return getCredentials(system, environmentPrefix + NAME_SEPARATOR + system.value());
	}

	@Override
	public HpcIntegratedSystemAccount getSystemAccountCredentials(HpcIntegratedSystem system,
			String discriminator) throws HpcException {
		if (system == null) {
			throw new HpcException("Null integrated system", HpcErrorType.INVALID_REQUEST_INPUT);
		}
		if (discriminator == null || !NAME_PART_PATTERN.matcher(discriminator).matches()) {
			throw new HpcException("Invalid secret discriminator (letters, digits and _+=.@- only): " + discriminator,
					HpcErrorType.INVALID_REQUEST_INPUT);
		}
		return getCredentials(system,
				environmentPrefix + NAME_SEPARATOR + system.value() + NAME_SEPARATOR + discriminator);
	}

	// ---------------------------------------------------------------------//
	// DisposableBean Implementation
	// ---------------------------------------------------------------------//

	@Override
	public void destroy() {
		if (secretsManagerClient != null) {
			secretsManagerClient.close();
			secretsManagerClient = null;
		}
		if (credentialsProvider != null) {
			credentialsProvider.close();
			credentialsProvider = null;
		}
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Read a secret from the secrets store and parse it into an integrated system account.
	 *
	 * @param system     The integrated system the secret belongs to.
	 * @param secretName The secret name.
	 * @return A new account with the username, password and integrated system set.
	 * @throws HpcException (SPRING_CONFIGURATION_ERROR) If the secret can't be read or is invalid.
	 */
	private HpcIntegratedSystemAccount getCredentials(HpcIntegratedSystem system, String secretName)
			throws HpcException {
		GetSecretValueResponse response = null;
		try {
			response = secretsManagerClient
					.getSecretValue(GetSecretValueRequest.builder().secretId(secretName).build());

		} catch (ResourceNotFoundException e) {
			throw configurationError(system, secretName, "was not found in the secrets store");

		} catch (AwsServiceException e) {
			String errorCode = e.awsErrorDetails() != null ? e.awsErrorDetails().errorCode() : null;
			throw new HpcException(
					secretDescription(system, secretName) + " could not be read from the secrets store"
							+ (StringUtils.isEmpty(errorCode) ? "" : " (error code: " + errorCode + ")"),
					HpcErrorType.SPRING_CONFIGURATION_ERROR);

		} catch (SdkException e) {
			// Client-side failure: the SDK message is not included (it isn't needed and may be verbose).
			throw new HpcException(secretDescription(system, secretName)
					+ " could not be read: the secrets store is unreachable, or the host's AWS credentials"
					+ " could not be loaded", HpcErrorType.SPRING_CONFIGURATION_ERROR);
		}

		// The version ID (not a secret) shows which version of a shared secret an app loaded.
		logger.info("Read secret {} (version {})", secretName, response.versionId());
		return parseCredentials(system, secretName, response.secretString());
	}

	/**
	 * Get a required string value from a secret, rejecting a blank value and the bundled properties'
	 * placeholder.
	 *
	 * @param secret     The parsed secret.
	 * @param key        The key of the value.
	 * @param system     The integrated system the secret belongs to.
	 * @param secretName The secret name.
	 * @return The value, verbatim (surrounding spaces included).
	 * @throws HpcException (SPRING_CONFIGURATION_ERROR) If the key is missing, or its value is not a
	 *                      string, is empty or blank, or is the "&lt; Configure Me &gt;" placeholder.
	 */
	private String getRequiredValue(JsonNode secret, String key, HpcIntegratedSystem system,
			String secretName) throws HpcException {
		JsonNode value = secret.get(key);
		if (value == null) {
			throw configurationError(system, secretName, "is missing key: " + key);
		}
		if (!value.isTextual()) {
			throw configurationError(system, secretName, "has a non-string value for key: " + key);
		}
		if (value.textValue().isEmpty()) {
			throw configurationError(system, secretName, "has an empty value for key: " + key);
		}
		if (StringUtils.isBlank(value.textValue())) {
			throw configurationError(system, secretName, "has a blank value for key: " + key);
		}
		if (value.textValue().trim().equals(CONFIGURE_ME_PLACEHOLDER)) {
			throw configurationError(system, secretName,
					"has the placeholder value " + CONFIGURE_ME_PLACEHOLDER + " for key: " + key);
		}
		return value.textValue();
	}

	/**
	 * Validate the environment prefix of the secret names. Surrounding whitespace (e.g. a trailing
	 * space in the properties file) is removed.
	 *
	 * @param environmentPrefix The environment prefix.
	 * @return The trimmed environment prefix.
	 * @throws HpcException (SPRING_CONFIGURATION_ERROR) If the trimmed prefix is empty or has a
	 *                      character not allowed in a secret name or a '/' (e.g. the bundled
	 *                      "&lt; Configure Me &gt;" placeholder).
	 */
	private static String validateEnvironmentPrefix(String environmentPrefix) throws HpcException {
		String prefix = StringUtils.trimToEmpty(environmentPrefix);
		if (!NAME_PART_PATTERN.matcher(prefix).matches()) {
			throw new HpcException("Invalid hpc.integration.secrets.environmentPrefix (letters, digits and "
					+ "_+=.@- only, no '/'): '" + environmentPrefix + "'", HpcErrorType.SPRING_CONFIGURATION_ERROR);
		}
		return prefix;
	}

	/**
	 * Create a configuration error about a secret.
	 *
	 * @param system     The integrated system the secret belongs to.
	 * @param secretName The secret name.
	 * @param problem    The problem found (must not contain a secret value).
	 * @return The exception.
	 */
	private static HpcException configurationError(HpcIntegratedSystem system, String secretName,
			String problem) {
		return new HpcException(secretDescription(system, secretName) + " " + problem,
				HpcErrorType.SPRING_CONFIGURATION_ERROR);
	}

	/**
	 * Describe a secret for error messages.
	 *
	 * @param system     The integrated system the secret belongs to.
	 * @param secretName The secret name.
	 * @return The description, e.g. "Secret DEV/AWS for system AWS".
	 */
	private static String secretDescription(HpcIntegratedSystem system, String secretName) {
		return "Secret " + secretName + " for system " + system.value();
	}
}
