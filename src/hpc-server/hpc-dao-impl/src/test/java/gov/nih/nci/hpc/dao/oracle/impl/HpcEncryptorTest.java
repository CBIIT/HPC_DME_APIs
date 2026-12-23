/**
 * HpcEncryptorTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.dao.oracle.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * Unit tests for {@link HpcEncryptor}.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcEncryptorTest {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// A fake 16-byte AES key.
	private static final String KEY = "0123456789abcdef";

	// A text to encrypt.
	private static final String TEXT = "test-secret-value";

	// ---------------------------------------------------------------------//
	// Unit Tests
	// ---------------------------------------------------------------------//

	/**
	 * After the key is set, encrypt and decrypt round-trip a string.
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testRoundTrip() throws HpcException {
		HpcEncryptor encryptor = new HpcEncryptor();
		encryptor.setKey(KEY);

		byte[] encrypted = encryptor.encrypt(TEXT);

		assertFalse(TEXT.equals(new String(encrypted)));
		assertEquals(TEXT, encryptor.decrypt(encrypted));
	}

	/**
	 * Encrypt and decrypt fail before the key is set (fail-closed).
	 */
	@Test
	public void testKeyNotApplied() {
		HpcEncryptor encryptor = new HpcEncryptor();

		IllegalStateException e = assertThrows(IllegalStateException.class, () -> encryptor.encrypt(TEXT));
		assertEquals(HpcEncryptor.KEY_NOT_APPLIED_MESSAGE, e.getMessage());
		e = assertThrows(IllegalStateException.class, () -> encryptor.decrypt(new byte[16]));
		assertEquals(HpcEncryptor.KEY_NOT_APPLIED_MESSAGE, e.getMessage());
	}

	/**
	 * After the key is cleared, encrypt and decrypt fail again (fail-closed after a failed startup).
	 *
	 * @throws HpcException on unexpected failure.
	 */
	@Test
	public void testClearKey() throws HpcException {
		HpcEncryptor encryptor = new HpcEncryptor();
		encryptor.setKey(KEY);

		encryptor.clearKey();

		IllegalStateException e = assertThrows(IllegalStateException.class, () -> encryptor.encrypt(TEXT));
		assertEquals(HpcEncryptor.KEY_NOT_APPLIED_MESSAGE, e.getMessage());
		assertThrows(IllegalStateException.class, () -> encryptor.decrypt(new byte[16]));
	}

	/**
	 * A key with an invalid AES length is rejected without the key or the cause in the error, and a
	 * null key is rejected.
	 */
	@Test
	public void testInvalidKey() {
		HpcEncryptor encryptor = new HpcEncryptor();

		HpcException e = assertThrows(HpcException.class, () -> encryptor.setKey("short-key"));
		assertEquals(HpcErrorType.SPRING_CONFIGURATION_ERROR, e.getErrorType());
		assertFalse(e.getMessage().contains("short-key"));
		assertNull(e.getCause());
		assertThrows(IllegalStateException.class, () -> encryptor.encrypt(TEXT));

		e = assertThrows(HpcException.class, () -> encryptor.setKey(null));
		assertEquals(HpcErrorType.SPRING_CONFIGURATION_ERROR, e.getErrorType());
	}

	/**
	 * The key from the secrets store is used exactly as the key from the properties was: a value
	 * encrypted with a cipher built as the pre-change constructor did decrypts with the encryptor,
	 * and vice versa.
	 *
	 * @throws Exception on unexpected failure.
	 */
	@Test
	public void testKeyEquivalenceWithPreChangeCipher() throws Exception {
		Cipher legacyEncrypt = Cipher.getInstance("AES");
		legacyEncrypt.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(KEY.getBytes(), "AES"));
		Cipher legacyDecrypt = Cipher.getInstance("AES");
		legacyDecrypt.init(Cipher.DECRYPT_MODE, new SecretKeySpec(KEY.getBytes(), "AES"));
		HpcEncryptor encryptor = new HpcEncryptor();
		encryptor.setKey(KEY);

		byte[] legacyEncrypted = legacyEncrypt.doFinal(TEXT.getBytes());
		assertEquals(TEXT, encryptor.decrypt(legacyEncrypted));

		byte[] encrypted = encryptor.encrypt(TEXT);
		assertEquals(TEXT, new String(legacyDecrypt.doFinal(encrypted)));
		assertArrayEquals(legacyEncrypted, encrypted);
	}
}
