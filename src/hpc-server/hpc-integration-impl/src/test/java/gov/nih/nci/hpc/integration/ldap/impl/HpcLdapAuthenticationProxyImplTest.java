/**
 * HpcLdapAuthenticationProxyImplTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.integration.ldap.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.naming.Context;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * Unit tests for {@link HpcLdapAuthenticationProxyImpl} service account credentials.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcLdapAuthenticationProxyImplTest {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// Fake service account credentials.
	private static final String USERNAME = "test-ldap-user";
	private static final String PASSWORD = "test-ldap-pass";

	// An LDAP URL nothing listens on (connecting to it is refused).
	private static final String URL = "ldap://127.0.0.1:1";

	// The error message when the service account credentials are not applied.
	private static final String NOT_APPLIED_MESSAGE = "LDAP service account credentials have not been applied";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The proxy under test.
	private HpcLdapAuthenticationProxyImpl ldapAuthenticationProxy = null;

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/** Create the proxy (without service account credentials). */
	@BeforeEach
	public void setUp() {
		ldapAuthenticationProxy = new HpcLdapAuthenticationProxyImpl(URL, "dc=test", "uid", "test.domain", "sn",
				"givenName", "nedId", "nihSac");
	}

	/**
	 * The service account credentials are set in the LDAP environment.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testSetServiceAccountCredentials() throws HpcException {
		ldapAuthenticationProxy.setServiceAccountCredentials(USERNAME, PASSWORD);

		assertEquals(USERNAME, ldapAuthenticationProxy.environment.get(Context.SECURITY_PRINCIPAL));
		assertEquals(PASSWORD, ldapAuthenticationProxy.environment.get(Context.SECURITY_CREDENTIALS));
	}

	/**
	 * Empty credentials are rejected with a message naming the argument, never the value, and are
	 * not applied.
	 */
	@Test
	public void testSetEmptyServiceAccountCredentials() {
		assertEmptyArgument("username", PASSWORD,
				() -> ldapAuthenticationProxy.setServiceAccountCredentials("", PASSWORD));
		assertEmptyArgument("username", PASSWORD,
				() -> ldapAuthenticationProxy.setServiceAccountCredentials(null, PASSWORD));
		assertEmptyArgument("password", USERNAME,
				() -> ldapAuthenticationProxy.setServiceAccountCredentials(USERNAME, ""));
		assertEmptyArgument("password", USERNAME,
				() -> ldapAuthenticationProxy.setServiceAccountCredentials(USERNAME, null));
		assertFalse(ldapAuthenticationProxy.environment.containsKey(Context.SECURITY_PRINCIPAL));
		assertFalse(ldapAuthenticationProxy.environment.containsKey(Context.SECURITY_CREDENTIALS));
	}

	/**
	 * Before the service account credentials are set, the directory lookups (and the DN lookup of
	 * authenticate) fail without contacting LDAP (no anonymous bind).
	 */
	@Test
	public void testLookupsBeforeServiceAccountCredentials() {
		assertNotApplied(() -> ldapAuthenticationProxy.getUserFirstLastName("test-user"));
		assertNotApplied(() -> ldapAuthenticationProxy.getDistinguishedName("test-user", "CN=", "dc=test"));
		assertNotApplied(() -> ldapAuthenticationProxy.getNihSac("test-ned-id"));
		assertNotApplied(() -> ldapAuthenticationProxy.authenticate("test-user", "test-user-pass"));
	}

	/**
	 * After the service account credentials are set, a lookup goes to LDAP (here it fails to
	 * connect).
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testLookupAfterServiceAccountCredentials() throws HpcException {
		ldapAuthenticationProxy.setServiceAccountCredentials(USERNAME, PASSWORD);

		HpcException e = assertThrows(HpcException.class,
				() -> ldapAuthenticationProxy.getUserFirstLastName("test-user"));

		assertEquals(HpcErrorType.LDAP_ERROR, e.getErrorType());
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Assert that a call fails with INVALID_REQUEST_INPUT naming the empty argument and not
	 * containing the other (non-empty) value.
	 *
	 * @param argumentName The expected argument name in the message.
	 * @param otherValue   The other argument's value, which must not be in the message.
	 * @param call         The call.
	 */
	private void assertEmptyArgument(String argumentName, String otherValue, Executable call) {
		HpcException e = assertThrows(HpcException.class, call);
		assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, e.getErrorType());
		assertTrue(e.getMessage().endsWith(argumentName), e.getMessage());
		assertFalse(e.getMessage().contains(otherValue), e.getMessage());
	}

	/**
	 * Assert that a call fails because the service account credentials are not applied.
	 *
	 * @param call The call.
	 */
	private void assertNotApplied(Executable call) {
		HpcException e = assertThrows(HpcException.class, call);
		assertEquals(HpcErrorType.UNEXPECTED_ERROR, e.getErrorType());
		assertEquals(NOT_APPLIED_MESSAGE, e.getMessage());
	}
}
