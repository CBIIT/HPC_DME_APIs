/**
 * HpcSecretsProxy.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.integration;

import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccount;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * HPC Secrets Proxy Interface.
 *
 * <p>Reads integrated system account credentials from a secrets store. Secrets are named
 * <code>&lt;environment prefix&gt;/&lt;integrated system&gt;[/&lt;discriminator&gt;]</code> and
 * hold exactly a <code>username</code> and a <code>password</code>.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public interface HpcSecretsProxy {
	/**
	 * Get the credentials of an integrated system account from the secrets store. The secret name is
	 * <code>&lt;environment prefix&gt;/&lt;system&gt;</code>.
	 *
	 * @param system The integrated system.
	 * @return A new account with the username, password and integrated system set.
	 * @throws HpcException If the system is null (INVALID_REQUEST_INPUT), or if the secret can't be
	 *                      read or doesn't hold valid credentials (SPRING_CONFIGURATION_ERROR).
	 */
	public HpcIntegratedSystemAccount getSystemAccountCredentials(HpcIntegratedSystem system)
			throws HpcException;

	/**
	 * Get the credentials of an integrated system account from the secrets store. The secret name is
	 * <code>&lt;environment prefix&gt;/&lt;system&gt;/&lt;discriminator&gt;</code>.
	 *
	 * @param system        The integrated system.
	 * @param discriminator The discriminator of the account within the system (letters, digits and
	 *                      _+=.@- only, as allowed in a secret name, no '/').
	 * @return A new account with the username, password and integrated system set.
	 * @throws HpcException If the system or discriminator is invalid (INVALID_REQUEST_INPUT), or if
	 *                      the secret can't be read or doesn't hold valid credentials
	 *                      (SPRING_CONFIGURATION_ERROR).
	 */
	public HpcIntegratedSystemAccount getSystemAccountCredentials(HpcIntegratedSystem system,
			String discriminator) throws HpcException;
}
