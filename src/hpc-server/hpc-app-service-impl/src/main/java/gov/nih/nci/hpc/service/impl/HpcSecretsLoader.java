/**
 * HpcSecretsLoader.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.service.impl;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import gov.nih.nci.hpc.dao.HpcOracleConnectionDAO;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.model.HpcSecretField;
import gov.nih.nci.hpc.domain.model.HpcSystemSecret;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.integration.HpcLdapAuthenticationProxy;
import gov.nih.nci.hpc.integration.HpcSecretsProxy;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;

/**
 * HPC Secrets Loader.
 *
 * <p>Reads the Oracle credentials and encryption key, the LDAP service account credentials and the
 * JWT signing key from the secrets store at startup, and applies them. Called by Spring as
 * init-method, before any bean that reads the Oracle DB at startup (they depend on it). The secrets
 * are read once: a change in the secrets store takes effect on the next restart.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcSecretsLoader {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// The fields of the Oracle secret.
	static final List<HpcSecretField> ORACLE_FIELDS = List.of(HpcSecretField.USERNAME, HpcSecretField.PASSWORD,
			HpcSecretField.KEY);

	// The fields of the LDAP secret.
	static final List<HpcSecretField> LDAP_FIELDS = List.of(HpcSecretField.USERNAME, HpcSecretField.PASSWORD);

	// The fields of the JWT secret.
	static final List<HpcSecretField> JWT_FIELDS = List.of(HpcSecretField.KEY);

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The secrets proxy.
	@Autowired
	private HpcSecretsProxy secretsProxy = null;

	// The Oracle connection DAO.
	@Autowired
	private HpcOracleConnectionDAO oracleConnectionDAO = null;

	// The LDAP authentication proxy.
	@Autowired
	private HpcLdapAuthenticationProxy ldapAuthenticationProxy = null;

	// The JWT signing key (null until loaded).
	private volatile String jwtSigningKey = null;

	// Indicator whether load() was called.
	private boolean loadCalled = false;

	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Constructor for Spring Dependency Injection. */
	HpcSecretsLoader() {}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	/**
	 * Read the Oracle, LDAP and JWT secrets from the secrets store, then apply the Oracle credentials
	 * and encryption key, the LDAP service account credentials and the JWT signing key. All the
	 * secrets are read before any is applied. Called once, by Spring as init-method.
	 *
	 * @throws HpcException If it was already called, even if that call failed (UNEXPECTED_ERROR), a secret can't be read or is
	 *                      invalid, the JWT key is not a valid HS256 signing key
	 *                      (SPRING_CONFIGURATION_ERROR), or a secret can't be applied (e.g. the Oracle DB rejects the
	 *                      credentials). Fails the startup.
	 */
	public synchronized void load() throws HpcException {
		if (loadCalled) {
			throw new HpcException(
					"load() was already called (a previous attempt succeeded or failed); restart the application",
					HpcErrorType.UNEXPECTED_ERROR);
		}
		loadCalled = true;

		HpcSystemSecret oracleSecret = secretsProxy.getSecret(HpcIntegratedSystem.ORACLE, ORACLE_FIELDS);
		HpcSystemSecret ldapSecret = secretsProxy.getSecret(HpcIntegratedSystem.LDAP, LDAP_FIELDS);
		HpcSystemSecret jwtSecret = secretsProxy.getSecret(HpcIntegratedSystem.JWT, JWT_FIELDS);
		validateJwtSigningKey(jwtSecret.getKey());

		oracleConnectionDAO.connect(oracleSecret.getUsername(), oracleSecret.getPassword(), oracleSecret.getKey());
		ldapAuthenticationProxy.setServiceAccountCredentials(ldapSecret.getUsername(), ldapSecret.getPassword());
		jwtSigningKey = jwtSecret.getKey();

		logger.info("Startup secrets applied: ORACLE, LDAP, JWT");
	}

	/**
	 * Get the JWT signing key.
	 *
	 * @return The JWT signing key.
	 * @throws HpcException (UNEXPECTED_ERROR) If the secrets have not been loaded.
	 */
	String getJwtSigningKey() throws HpcException {
		String key = jwtSigningKey;
		if (key == null) {
			throw new HpcException("The JWT signing key has not been loaded", HpcErrorType.UNEXPECTED_ERROR);
		}
		return key;
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Validate the JWT signing key by signing and parsing a test token the same way as the security
	 * service, so a key that is not Base64 or is shorter than 256 bits fails the startup instead of
	 * every token request.
	 *
	 * @param key The JWT signing key.
	 * @throws HpcException (SPRING_CONFIGURATION_ERROR) If the key can't sign or verify an HS256 token.
	 */
	private void validateJwtSigningKey(String key) throws HpcException {
		try {
			String token = Jwts.builder().subject("startup-check").signWith(SignatureAlgorithm.HS256, key)
					.compact();
			Jwts.parser().setSigningKey(key).build().parse(token);

		} catch (RuntimeException e) {
			// The jjwt exception is not included, so no part of the key can leak into the error.
			throw new HpcException(
					"The key of the JWT secret is not a valid HS256 signing key (Base64, at least 256 bits)",
					HpcErrorType.SPRING_CONFIGURATION_ERROR, HpcIntegratedSystem.JWT);
		}
	}
}
