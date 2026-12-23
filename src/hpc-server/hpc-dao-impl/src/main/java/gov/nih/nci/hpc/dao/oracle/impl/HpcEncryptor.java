/**
 * HpcEncryptor.java
 *
 * Copyright SVG, Inc.
 * Copyright Leidos Biomedical Research, Inc
 * 
 * Distributed under the OSI-approved BSD 3-Clause License.
 * See http://ncip.github.com/HPC/LICENSE.txt for details.
 */

package gov.nih.nci.hpc.dao.oracle.impl;

import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.exception.HpcException;

import java.security.InvalidKeyException;
import java.security.Key;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>
 * HPC Encryptor. The Oracle encryption key is read from the secrets store at startup and set by
 * {@link HpcOracleConnectionDAOImpl}. Until then, it neither encrypts nor decrypts.
 * </p>
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */

public class HpcEncryptor
{ 
    //---------------------------------------------------------------------//
    // Constants
    //---------------------------------------------------------------------//
	
	// The error message when the encryptor is used before the key is set.
	static final String KEY_NOT_APPLIED_MESSAGE = "Oracle encryption key has not been applied";
	
    //---------------------------------------------------------------------//
    // Instance members
    //---------------------------------------------------------------------//
	
	// Ciphers (set once, at startup, by setKey; cleared by clearKey if the startup fails).
	private volatile Cipher encryptCipher = null;
	private volatile Cipher decryptCipher = null;
	
	// The logger instance.
	private final Logger logger = 
			             LoggerFactory.getLogger(this.getClass().getName());
	
    //---------------------------------------------------------------------//
    // Constructors
    //---------------------------------------------------------------------//
	
    /**
     * Constructor for Spring Dependency Injection.
     */
    public HpcEncryptor()
    {
    }
    
    //---------------------------------------------------------------------//
    // Methods
    //---------------------------------------------------------------------//
    
    /**
     * Set the encryption key: build the AES ciphers from the key bytes, used verbatim.
     * 
     * @param key The encryption key (AES; 16, 24 or 32 bytes).
     * @throws HpcException If the key is null (SPRING_CONFIGURATION_ERROR), rejected by AES
     *                      (SPRING_CONFIGURATION_ERROR, without the key), or the AES cipher can't
     *                      be created (UNEXPECTED_ERROR).
     */
    void setKey(String key) throws HpcException
    {
    	if(key == null) {
    	   throw new HpcException("Null Key",
    			                  HpcErrorType.SPRING_CONFIGURATION_ERROR);
    	}
    	
    	Key aesKey = new SecretKeySpec(key.getBytes(), "AES");
    	Cipher encrypt = null;
    	Cipher decrypt = null;
    	try {
    		 encrypt = Cipher.getInstance("AES");
    		 decrypt = Cipher.getInstance("AES");
    		 
    	} catch(Exception e) {
    		    throw new HpcException("Failed to instantiate an AES Cipher", 
    		    	                   HpcErrorType.UNEXPECTED_ERROR, e);
    	}
    	try {
    		 encrypt.init(Cipher.ENCRYPT_MODE, aesKey);
    		 decrypt.init(Cipher.DECRYPT_MODE, aesKey);
    		 
    	} catch(InvalidKeyException e) {
    		    // The exception is not chained: its message may include the key length.
    		    throw new HpcException("Invalid Oracle encryption key (AES requires 16, 24 or 32 bytes)",
    		    	                   HpcErrorType.SPRING_CONFIGURATION_ERROR);
    	}
    	
    	encryptCipher = encrypt;
    	decryptCipher = decrypt;
    }
    
    /**
     * Clear the encryption key, so the encryptor neither encrypts nor decrypts until a key is set.
     * Used when the startup fails after the key was set.
     */
    void clearKey()
    {
    	encryptCipher = null;
    	decryptCipher = null;
    }
    
    /**
     * Encrypt text.
     * 
     * @param text The text to encrypt.
     * @return The encrypted text.
     * @throws IllegalStateException If the encryption key has not been set.
     */
	public byte[] encrypt(String text)
	{
		Cipher cipher = appliedCipher(encryptCipher);
		try {
		     return cipher.doFinal(text.getBytes());
		     
		} catch(Exception e) {
			    logger.error("Failed to encrypt: " + e);
		}
		
		return null;    
	}
 
    /**
     * Decrypt text.
     * 
     * @param binary The binary to decrypt.
     * @return The decrypted text.
     * @throws IllegalStateException If the encryption key has not been set.
     */
	public String decrypt(byte[] binary) 
	{
		Cipher cipher = appliedCipher(decryptCipher);
		try {
		     return new String(cipher.doFinal(binary));
		     
		} catch(Exception e) {
			    logger.error("Failed to decrypt: " + e);
		}
		
		return null; 
	}
    
    //---------------------------------------------------------------------//
    // Helper Methods
    //---------------------------------------------------------------------//
    
    /**
     * Check that the encryption key has been set, reading the cipher once so a concurrent
     * clearKey can't cause a NullPointerException.
     * 
     * @param cipher The cipher field value.
     * @return The cipher.
     * @throws IllegalStateException If the encryption key has not been set.
     */
	private Cipher appliedCipher(Cipher cipher)
	{
		if(cipher == null) {
		   throw new IllegalStateException(KEY_NOT_APPLIED_MESSAGE);
		}
		return cipher;
	}
}

