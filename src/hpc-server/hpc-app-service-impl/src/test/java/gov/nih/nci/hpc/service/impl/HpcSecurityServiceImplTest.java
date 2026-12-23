/**
 * HpcSecurityServiceImplTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import gov.nih.nci.hpc.dao.HpcSystemAccountDAO;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.model.HpcAuthenticationTokenClaims;
import gov.nih.nci.hpc.domain.user.HpcAuthenticationType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccount;
import gov.nih.nci.hpc.exception.HpcException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;

/**
 * Unit tests for {@link HpcSecurityServiceImpl} signing and validating authentication tokens with
 * the JWT signing key from the secrets store.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
@ExtendWith(MockitoExtension.class)
public class HpcSecurityServiceImplTest {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// Fake JWT signing keys (Base64 of at least 256 bits, as jjwt requires for HS256).
	private static final String JWT_KEY = "dGVzdC1qd3Qta2V5LXRlc3Qtand0LWtleS10ZXN0LWp3dA==";
	private static final String OTHER_JWT_KEY = "b3RoZXItand0LWtleS1vdGhlci1qd3Qta2V5LW90aGVy";

	// The fake user ID.
	private static final String USER_ID = "test-user";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The mocked secrets loader.
	@Mock
	private HpcSecretsLoader secretsLoader = null;

	// The mocked system account locator.
	@Mock
	private HpcSystemAccountLocator systemAccountLocator = null;

	// The mocked system account DAO.
	@Mock
	private HpcSystemAccountDAO systemAccountDAO = null;

	// The security service under test.
	@InjectMocks
	private HpcSecurityServiceImpl securityService = null;

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/**
	 * Set the token expiration periods and stub the JWT signing key.
	 *
	 * @throws HpcException never (declared by the stubbed method).
	 */
	@BeforeEach
	public void setUp() throws HpcException {
		ReflectionTestUtils.setField(securityService, "authenticationTokenExpirationPeriod", 60);
		ReflectionTestUtils.setField(securityService, "authenticationTokenExpirationPeriodSso", 60);
		ReflectionTestUtils.setField(securityService, "dataManagementExpirationPeriod", 60);
		lenient().when(secretsLoader.getJwtSigningKey()).thenReturn(JWT_KEY);
	}

	/**
	 * A token created by the service with the key from the secrets store validates.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testCreatedTokenValidates() throws HpcException {
		HpcAuthenticationTokenClaims claims = new HpcAuthenticationTokenClaims();
		claims.setUserId(USER_ID);
		claims.setDataManagementAccount(dataManagementAccount());

		String token = securityService.createAuthenticationToken(HpcAuthenticationType.LDAP, claims);
		HpcAuthenticationTokenClaims parsed = securityService.parseAuthenticationToken(token);

		assertNotNull(parsed);
		assertEquals(USER_ID, parsed.getUserId());
		assertEquals(USER_ID, parsed.getDataManagementAccount().getUsername());
	}

	/**
	 * A token signed as before the change (the key from the properties, same jjwt String overload)
	 * validates with the same key from the secrets store, so issued tokens stay valid.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testPreChangeTokenValidates() throws HpcException {
		HpcAuthenticationTokenClaims parsed = securityService.parseAuthenticationToken(signedToken(JWT_KEY));

		assertNotNull(parsed);
		assertEquals(USER_ID, parsed.getUserId());
	}

	/**
	 * A token signed with a different key is rejected.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testTokenSignedWithOtherKeyRejected() throws HpcException {
		assertNull(securityService.parseAuthenticationToken(signedToken(OTHER_JWT_KEY)));
	}

	/**
	 * A system account is written inside the locator's write-and-reload transaction (never before
	 * it), and a reload failure (e.g. an unreadable AWS secret) propagates to the caller, so the
	 * locator rolls the write back.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testAddSystemAccountWrittenInReloadTransaction() throws HpcException {
		HpcIntegratedSystemAccount aws = new HpcIntegratedSystemAccount();
		aws.setIntegratedSystem(HpcIntegratedSystem.AWS);
		aws.setUsername("ignored-user");
		aws.setPassword("ignored-pass");
		HpcException reloadFailure = new HpcException("Invalid AWS secret", HpcErrorType.SPRING_CONFIGURATION_ERROR);
		doAnswer(invocation -> {
			verifyNoInteractions(systemAccountDAO);
			((HpcSystemAccountLocator.SystemAccountsWrite) invocation.getArgument(0)).write();
			throw reloadFailure;
		}).when(systemAccountLocator).writeAndReload(any());

		assertSame(reloadFailure, assertThrows(HpcException.class,
				() -> securityService.addSystemAccount(aws, HpcDataTransferType.S_3, "test-classifier")));

		verify(systemAccountDAO).upsert(aws, HpcDataTransferType.S_3, "test-classifier");
		verify(systemAccountLocator, never()).reload();
	}

	/**
	 * Systems whose credentials are read only from the secrets store can't be registered: the account
	 * is rejected before anything is written or reloaded.
	 *
	 * @param system The secrets-store-only system.
	 */
	@ParameterizedTest
	@EnumSource(value = HpcIntegratedSystem.class, names = { "TRINO", "JWT" })
	public void testAddSecretsStoreOnlySystemAccountRejected(HpcIntegratedSystem system) {
		HpcIntegratedSystemAccount account = new HpcIntegratedSystemAccount();
		account.setIntegratedSystem(system);
		account.setUsername("test-user");
		account.setPassword("test-pass");

		HpcException e = assertThrows(HpcException.class,
				() -> securityService.addSystemAccount(account, HpcDataTransferType.S_3, "test-classifier"));

		assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, e.getErrorType());
		verifyNoInteractions(systemAccountLocator, systemAccountDAO);
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Build a token directly with jjwt, exactly as the service did before the change.
	 *
	 * @param key The signing key.
	 * @return The signed token.
	 */
	@SuppressWarnings("deprecation")
	private String signedToken(String key) {
		Calendar expiration = Calendar.getInstance();
		expiration.add(Calendar.MINUTE, 60);
		Map<String, Object> claims = new HashMap<>();
		claims.put("UserName", USER_ID);
		claims.put("DataManagementAccount",
				"{\"integratedSystem\":\"IRODS\",\"username\":\"" + USER_ID + "\",\"password\":\"\",\"properties\":{}}");
		claims.put("DataManagementAccountExpiration", expiration.getTime());
		return Jwts.builder().setSubject("HPCAuthenticationToken").setClaims(claims)
				.setExpiration(expiration.getTime()).signWith(SignatureAlgorithm.HS256, key).compact();
	}

	/**
	 * Build a data management (iRODS) account.
	 *
	 * @return The data management account.
	 */
	private HpcIntegratedSystemAccount dataManagementAccount() {
		HpcIntegratedSystemAccount account = new HpcIntegratedSystemAccount();
		account.setIntegratedSystem(HpcIntegratedSystem.IRODS);
		account.setUsername(USER_ID);
		account.setPassword("");
		return account;
	}
}
