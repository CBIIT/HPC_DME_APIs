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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import gov.nih.nci.hpc.dao.HpcSystemAccountDAO;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccount;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * Unit tests for {@link HpcSecurityServiceImpl} system account registration.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
@ExtendWith(MockitoExtension.class)
public class HpcSecurityServiceImplTest {
	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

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
	 * Trino credentials are read only from the secrets store, so registering a Trino account is
	 * rejected before anything is written or reloaded.
	 */
	@Test
	public void testAddTrinoSystemAccountRejected() {
		HpcIntegratedSystemAccount trino = new HpcIntegratedSystemAccount();
		trino.setIntegratedSystem(HpcIntegratedSystem.TRINO);
		trino.setUsername("test-trino-user");
		trino.setPassword("test-trino-pass");

		HpcException e = assertThrows(HpcException.class,
				() -> securityService.addSystemAccount(trino, HpcDataTransferType.S_3, "test-classifier"));

		assertEquals(HpcErrorType.INVALID_REQUEST_INPUT, e.getErrorType());
		verifyNoInteractions(systemAccountLocator, systemAccountDAO);
	}
}
