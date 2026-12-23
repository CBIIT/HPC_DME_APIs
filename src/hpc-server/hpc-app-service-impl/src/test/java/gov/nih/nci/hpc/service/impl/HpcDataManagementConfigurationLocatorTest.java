/**
 * HpcDataManagementConfigurationLocatorTest.java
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import gov.nih.nci.hpc.dao.HpcDataManagementConfigurationDAO;
import gov.nih.nci.hpc.domain.datatransfer.HpcArchive;
import gov.nih.nci.hpc.domain.datatransfer.HpcArchiveType;
import gov.nih.nci.hpc.domain.datatransfer.HpcDataTransferType;
import gov.nih.nci.hpc.domain.model.HpcDataManagementConfiguration;
import gov.nih.nci.hpc.domain.model.HpcDataTransferConfiguration;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.integration.HpcDataManagementProxy;


/**
 * HPC Data Management Configuration Locator Test.
 *
 * @author <a href="mailto:sunita.menon@nih.gov">Sunita Menon</a>
 */
@ExtendWith(MockitoExtension.class)
public class HpcDataManagementConfigurationLocatorTest {

  // ---------------------------------------------------------------------//
  // Instance members
  // ---------------------------------------------------------------------//

  
  @InjectMocks
  HpcDataManagementConfigurationLocator dataManagementConfigurationLocator;
  
  //The Data Management Configuration DAO instance.
  @Mock
  HpcDataManagementConfigurationDAO dataManagementConfigurationDAO;
 
  @Mock
  HpcDataManagementProxy dataManagementProxy;

  List<HpcDataManagementConfiguration>  configurations = null;

  @BeforeEach
  public void init() throws HpcException {
	 
      configurations = new ArrayList<HpcDataManagementConfiguration>();
	  HpcDataManagementConfiguration configuration = new HpcDataManagementConfiguration();
	  configuration.setId("someId1");
	  String basepath = "/CCR_CMM_Archive";
	  configuration.setDoc("CMM");
	  configuration.setBasePath(basepath);
	    
	  HpcDataTransferConfiguration globusConfiguration = new HpcDataTransferConfiguration();
	  HpcArchive hpcGlobusArchive = new HpcArchive();
	  globusConfiguration.setBaseArchiveDestination(hpcGlobusArchive);
	  configuration.setGlobusConfiguration(globusConfiguration);
	  configuration.setS3UploadConfigurationId("S3_CONFIG_ID");
	  configuration.setS3DefaultDownloadConfigurationId("S3_CONFIG_ID");
	    
	  configurations.add(configuration);
	    
	  Mockito.lenient().when(dataManagementConfigurationDAO.getDataManagementConfigurations()).thenReturn(configurations);
	   
	  Mockito.lenient().when(dataManagementProxy.getRelativePath(basepath)).thenReturn(basepath);
	  
	  HpcDataTransferConfiguration s3Configuration = new HpcDataTransferConfiguration();
	  HpcArchive hpcS3Archive = new HpcArchive();
	  hpcS3Archive.setType(HpcArchiveType.ARCHIVE);
	  s3Configuration.setBaseArchiveDestination(hpcS3Archive);
	  s3Configuration.setId("S3_CONFIG_ID");
	  s3Configuration.setArchiveProvider(HpcIntegratedSystem.CLEVERSAFE);
	  List<HpcDataTransferConfiguration> s3ArchiveConfigurations = new ArrayList<>();
	  s3ArchiveConfigurations.add(s3Configuration);
	  
	  Mockito.lenient().when(dataManagementConfigurationDAO.getS3ArchiveConfigurations()).thenReturn(s3ArchiveConfigurations);
	    
	  // This causes the DAO to update the configuratorLocator cache 
	  dataManagementConfigurationLocator.reload();
  }
  
  //---------------------------------------------------------------------//
  // Unit Tests
  //---------------------------------------------------------------------//

  /**
   * Success test: get docs
   * 
   * @throws HpcException
   */
  @Test
  public void testGetDocs() throws HpcException {
	  
	//Read the value from the configuratorLocator - it should be same as the setup data
	Set<String> docs = dataManagementConfigurationLocator.getDocs();
	assertNotNull(docs);
	assertEquals(docs.size(), 1);
	assertTrue(docs.contains("CMM"));

  }

  /**
   * Published configuration views cannot be mutated outside the locator.
   */
  @Test
  public void testPublishedSnapshotViewsAreImmutable() {
      assertThrows(UnsupportedOperationException.class, () -> dataManagementConfigurationLocator.getDocs().add("NEW"));
      assertThrows(UnsupportedOperationException.class, () -> dataManagementConfigurationLocator.getBasePaths().clear());
      assertThrows(UnsupportedOperationException.class, () -> dataManagementConfigurationLocator.values().clear());
      assertThrows(UnsupportedOperationException.class, () -> dataManagementConfigurationLocator.entrySet().clear());
  }
  
  
  /**
   * Success test: get archiveDataTransferType
   * 
   * @throws HpcException
   */
  @Test
  public void testGetArchiveDataTransferType() throws HpcException {
	    
	  //This is from the setup data loaded in init method
	  HpcDataTransferType type = dataManagementConfigurationLocator.getArchiveDataTransferType("someId1");
	  assertEquals(type, HpcDataTransferType.S_3);
	    
  }
  
  
  /**
   * Success test: getConfigurationId
   */
  @Test
  public void testGetConfigurationId() {
      String configurationId = dataManagementConfigurationLocator.getConfigurationId("/CCR_CMM_Archive");
	  assertEquals(configurationId, "someId1");
	  
  }
  
  /**
   * Success test: get dataTransferconfiguration
   * 
   * @throws HpcException
   */
  @Test
  public void testGetDataTransferConfigurationC() throws HpcException {
	    
	  //This is from the setup data loaded in init method
      HpcDataTransferConfiguration transferConfig = 
	    	dataManagementConfigurationLocator.getDataTransferConfiguration("someId1", "S3_CONFIG_ID", HpcDataTransferType.S_3);
	  assertEquals(transferConfig.getBaseArchiveDestination().getType(), HpcArchiveType.ARCHIVE);
	    
  }
  
  
  /**
   * Failure test: Throw invalid path exception if basepath format not correct
   * 
   *  @throws HpcException
   */
  @Test
  public void testInvalidPathNoSlash() throws HpcException {
	  
	  //Setup test data
	  
      HpcDataManagementConfiguration configuration = new HpcDataManagementConfiguration();
      configuration.setId("someId2");
      String basepath = "FNL_SF_Archive";
      configuration.setDoc("FNLCR");
      configuration.setBasePath(basepath);
    
      configurations.add(configuration);
      Mockito.lenient().when(dataManagementConfigurationDAO.getDataManagementConfigurations()).thenReturn(configurations);
      Mockito.lenient().when(dataManagementProxy.getRelativePath(basepath)).thenReturn(basepath);
    
      //Exception is thrown because there is no "/" in the basepath
      HpcException e = assertThrows(HpcException.class, () -> dataManagementConfigurationLocator.reload());
      assertEquals("Invalid base path [" + basepath + "]. Only one level path supported.", e.getMessage());
   
  }
  
  
  /**
   * Failure test: Throw invalid path exception if basepath format not correct
   * 
   * @throws HpcException
   */
  @Test
  public void testInvalidPathMultipleSlashes() throws HpcException {
	  
	  //Setup test data
	  
      HpcDataManagementConfiguration configuration = new HpcDataManagementConfiguration();
      configuration.setId("someId2");
      String basepath = "/FNL_SF_Archive/Test";
      configuration.setDoc("FNLCR");
      configuration.setBasePath(basepath);
    
      configurations.add(configuration);
      Mockito.lenient().when(dataManagementConfigurationDAO.getDataManagementConfigurations()).thenReturn(configurations);
      Mockito.lenient().when(dataManagementProxy.getRelativePath(basepath)).thenReturn(basepath);
    
      //Exception is thrown because there is no "/" in the basepath
      HpcException e = assertThrows(HpcException.class, () -> dataManagementConfigurationLocator.reload());
      assertEquals("Invalid base path [" + basepath + "]. Only one level path supported.", e.getMessage());
   
  }
  
  
  /**
   * Failure test: Throw invalid path exception if basepath format not correct
   * 
   * @throws HpcException
   */
  @Test
  public void testInvalidPathDuplicate() throws HpcException {
	  
	  //Setup test data
	  
      HpcDataManagementConfiguration configuration = new HpcDataManagementConfiguration();
      configuration.setId("someId2");
      String basepath = "/CCR_CMM_Archive";
      configuration.setDoc("FNLCR");
      configuration.setBasePath(basepath);
    
      configurations.add(configuration);
      Mockito.lenient().when(dataManagementConfigurationDAO.getDataManagementConfigurations()).thenReturn(configurations);
      Mockito.lenient().when(dataManagementProxy.getRelativePath(basepath)).thenReturn(basepath);
    
      //Exception is thrown because there is no "/" in the basepath
      HpcException e = assertThrows(HpcException.class, () -> dataManagementConfigurationLocator.reload());
      assertEquals("Duplicate base-path in data management configurations:/CCR_CMM_Archive", e.getMessage());
   
  }
  
  
  
  
  /**
   * Failure test: Throw invalid archive type exception if archive type not correct
   * 
   * @throws HpcException
   */
  @Test
  public void testInvalidArchiveTypeConfiguration() throws HpcException {
	  
	  //Setup test data
	  
      HpcDataManagementConfiguration configuration = new HpcDataManagementConfiguration();
      configuration.setId("someId2");
      String basepath = "/FNL_SF_Archive";
      configuration.setDoc("FNLCR");
      configuration.setBasePath(basepath);
    
      HpcDataTransferConfiguration globusConfiguration = new HpcDataTransferConfiguration();
      HpcArchive hpcGlobusArchive = new HpcArchive();
      hpcGlobusArchive.setType(HpcArchiveType.ARCHIVE);
      globusConfiguration.setBaseArchiveDestination(hpcGlobusArchive);
      configuration.setGlobusConfiguration(globusConfiguration);
      
      configurations.add(configuration);
      Mockito.lenient().when(dataManagementConfigurationDAO.getDataManagementConfigurations()).thenReturn(configurations);
      Mockito.lenient().when(dataManagementConfigurationDAO.getS3ArchiveConfigurations()).thenReturn(new ArrayList<HpcDataTransferConfiguration>());
      Mockito.lenient().when(dataManagementProxy.getRelativePath(basepath)).thenReturn(basepath);
    
      // Exception is thrown because no type is set for either hpcS3Archive nor hpcGlobusArchive
      HpcException e = assertThrows(HpcException.class, () -> dataManagementConfigurationLocator.reload());
      assertEquals("Could not locate S3 archive configuration: S3_CONFIG_ID", e.getMessage());
  }
  
  
  /**
   * Failure test: a failed reload keeps the previously published configurations
   * 
   * @throws HpcException
   */
  @Test
  public void testFailedReloadKeepsPublishedConfigurations() throws HpcException {
	  
      HpcDataManagementConfiguration configuration = new HpcDataManagementConfiguration();
      configuration.setId("someId2");
      String basepath = "/CCR_CMM_Archive";
      configuration.setDoc("FNLCR");
      configuration.setBasePath(basepath);
      configurations.add(configuration);

      // Fails on the duplicate base path, after the first configuration was loaded.
      assertThrows(HpcException.class, () -> dataManagementConfigurationLocator.reload());

      assertEquals("someId1", dataManagementConfigurationLocator.getConfigurationId("/CCR_CMM_Archive"));
      assertNotNull(dataManagementConfigurationLocator.get("someId1"));
      assertEquals(1, dataManagementConfigurationLocator.size());
      assertEquals(Set.of("CMM"), dataManagementConfigurationLocator.getDocs());
      assertNotNull(dataManagementConfigurationLocator.getS3ArchiveConfiguration("S3_CONFIG_ID"));
  }
  
  
  /**
   * Success test: a reload publishes the new configurations and removes the ones no longer in the DB
   * 
   * @throws HpcException
   */
  @Test
  public void testReloadReplacesConfigurations() throws HpcException {
	  
      HpcDataManagementConfiguration configuration = configurations.get(0);
      configuration.setId("someId3");
      configuration.setDoc("NEW");

      dataManagementConfigurationLocator.reload();

      assertNull(dataManagementConfigurationLocator.get("someId1"));
      assertEquals(HpcDataTransferType.S_3, dataManagementConfigurationLocator.getArchiveDataTransferType("someId3"));
      assertEquals(1, dataManagementConfigurationLocator.size());
      assertEquals(Set.of("NEW"), dataManagementConfigurationLocator.getDocs());
  }
  
  
  /**
   * Failure test: get archiveDataTransferType
   * 
   * @throws HpcException
   */
  @Test
  public void testNoArchiveDataTransferType() throws HpcException {
	    
	  //Exception is thrown because someIdx configuration id does not exist
      HpcException e = assertThrows(HpcException.class,
              () -> dataManagementConfigurationLocator.getArchiveDataTransferType("someIdx"));
      assertEquals("Could not locate configuration: someIdx", e.getMessage());
	    
  }
  
 
  /**
   * Failure test: get dataTransferconfiguration
   * 
   * @throws HpcException
   */
  @Test
  public void testNoDataTransferConfiguration() throws HpcException {
	    
	 
	  //Exception is thrown because someIdx configuration id does not exist
      HpcException e = assertThrows(HpcException.class, () -> dataManagementConfigurationLocator
              .getDataTransferConfiguration("someIdx", "SomeS3Config", HpcDataTransferType.S_3));
      assertEquals("Could not locate data transfer configuration: someIdx, S_3, S3 Archive: SomeS3Config",
              e.getMessage());
	  
	    
  }
  
  
 
  
}
