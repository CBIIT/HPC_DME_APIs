/**
 * HpcS3Connection.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.integration.aws.s3.v1.impl;

import java.util.Base64;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.spec.SecretKeySpec;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;

import com.amazonaws.AmazonClientException;
import com.amazonaws.ClientConfiguration;
import com.amazonaws.auth.AWSStaticCredentialsProvider;
import com.amazonaws.auth.BasicAWSCredentials;
import com.amazonaws.client.builder.AwsClientBuilder.EndpointConfiguration;
import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.AmazonS3ClientBuilder;
import com.amazonaws.services.s3.AmazonS3EncryptionClientV2Builder;
import com.amazonaws.services.s3.model.CryptoConfigurationV2;
import com.amazonaws.services.s3.model.CryptoMode;
import com.amazonaws.services.s3.model.CryptoRangeGetMode;
import com.amazonaws.services.s3.model.EncryptionMaterials;
import com.amazonaws.services.s3.model.StaticEncryptionMaterialsProvider;
import com.amazonaws.services.s3.transfer.TransferManager;
import com.amazonaws.services.s3.transfer.TransferManagerBuilder;

import gov.nih.nci.hpc.domain.datatransfer.HpcS3Account;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystem;
import gov.nih.nci.hpc.domain.user.HpcIntegratedSystemAccount;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * HPC S3 Connection.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcS3Connection {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// 5GB in bytes
	private static final long FIVE_GB = 5368709120L;

	// Google Storage S3 URL.
	private static final String GOOGLE_STORAGE_URL = "https://storage.googleapis.com";

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// A list of S3 3rd party providers that require connection w/ path-style
	// enabled.
	private Set<HpcIntegratedSystem> pathStyleAccessEnabledProviders = new HashSet<>();

	// The multipart upload minimum part size.
	@Value("${hpc.integration.s3.minimumUploadPartSize}")
	private Long minimumUploadPartSize = null;

	// The multipart upload threshold.
	@Value("${hpc.integration.s3.multipartUploadThreshold}")
	private Long multipartUploadThreshold = null;

	// The socket timeout.
	@Value("${hpc.integration.s3.socketTimeout}")
	private Integer socketTimeout = null;

	// The connection timeout
	@Value("${hpc.integration.s3.connectionTimeout}")
	private Integer connectionTimeout = null;

	// The TCP keep alive timer setting
	@Value("${hpc.integration.s3.useTcpKeepAlive}")
	private Boolean useTcpKeepAlive = false;

	// The max number of error retries
	@Value("${hpc.integration.s3.maxErrorRetries}")
	private Integer maxErrorRetries = null;

	// The max number of http connections
	@Value("${hpc.integration.s3.maxConnections}")
	private Integer maxConnections = null;

	//Prevent the client from dropping lagging connections
	@Value("${hpc.integration.s3.validateAfterInactivityMillis}")
	private Integer validateAfterInactivityMillis = null;

	// Disable SSL certificate checking (for development/testing only)
	@Value("${hpc.integration.s3.disableCertChecking}")
	private Boolean disableCertChecking = false;

	// The executor service to be used by AWSTransferManager
	private ExecutorService executorService = null;

	// The logger instance.
	private final Logger logger = LoggerFactory.getLogger(getClass().getName());

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/**
	 * Constructor for Spring Dependency Injection.
	 * 
	 * @param pathStyleAccessEnabledProviders  A list of S3 3rd party providers that
	 *                                         require connection w/ path-style
	 *                                         enabled.
	 * @param awsTransferManagerThreadPoolSize The thread pool size to be used for
	 *                                         AWS transfer manager
	 */
	private HpcS3Connection(String pathStyleAccessEnabledProviders, int awsTransferManagerThreadPoolSize) {
		for (String s3Provider : pathStyleAccessEnabledProviders.split(",")) {
			this.pathStyleAccessEnabledProviders.add(HpcIntegratedSystem.fromValue(s3Provider));
		}

		// Instantiate the executor service for AWS transfer manager.
		executorService = Executors.newFixedThreadPool(awsTransferManagerThreadPoolSize,
				Executors.defaultThreadFactory());
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	/**
	 * Authenticate a (system) data transfer account to S3 (AWS or 3rd Party
	 * Provider)
	 *
	 * @param dataTransferAccount A data transfer account to authenticate.
	 * @param s3URLorRegion       The S3 URL if authenticating with a 3rd party S3
	 *                            Provider (Cleversafe, Cloudian, etc), or Region if
	 *                            authenticating w/ AWS.
	 * @param encryptionAlgorithm (Optional) The encryption algorithm.
	 * @param encryptionKey       (Optional) The encryption key.
	 * @return An authenticated TransferManager object, or null if authentication
	 *         failed.
	 * @throws HpcException if authentication failed
	 */
	public Object authenticate(HpcIntegratedSystemAccount dataTransferAccount, String s3URLorRegion,
			String encryptionAlgorithm, String encryptionKey) throws HpcException {
		if (dataTransferAccount.getIntegratedSystem().equals(HpcIntegratedSystem.AWS)) {
			return authenticateAWS(dataTransferAccount.getUsername(), dataTransferAccount.getPassword(), s3URLorRegion,
					encryptionAlgorithm, encryptionKey);
		} else {
			// Determine if this S3 provider require path-style enabled.
			boolean pathStyleAccessEnabled = pathStyleAccessEnabledProviders
					.contains(dataTransferAccount.getIntegratedSystem());

			return authenticateS3Provider(dataTransferAccount.getUsername(), dataTransferAccount.getPassword(),
					s3URLorRegion, pathStyleAccessEnabled, dataTransferAccount.getIntegratedSystem(),
					encryptionAlgorithm, encryptionKey);
		}
	}

	/**
	 * Authenticate a (user) S3 account (AWS or 3rd Party Provider)
	 *
	 * @param s3Account AWS S3 account.
	 * @return TransferManager
	 * @throws HpcException if authentication failed
	 */
	public Object authenticate(HpcS3Account s3Account) throws HpcException {
		if (!StringUtils.isEmpty(s3Account.getRegion())) {
			return authenticateAWS(s3Account.getAccessKey(), s3Account.getSecretKey(), s3Account.getRegion(), null,
					null);
		} else {
			// Default S3 provider require path-style enabled to true if not provided by the
			// user.
			boolean pathStyleAccessEnabled = Optional.ofNullable(s3Account.getPathStyleAccessEnabled()).orElse(true);

			return authenticateS3Provider(s3Account.getAccessKey(), s3Account.getSecretKey(), s3Account.getUrl(),
					pathStyleAccessEnabled, HpcIntegratedSystem.USER_S_3_PROVIDER, null, null);
		}
	}

	/**
	 * Get S3 Transfer Manager from an authenticated token.
	 *
	 * @param authenticatedToken An authenticated token.
	 * @return A transfer manager object.
	 * @throws HpcException on invalid authentication token.
	 */
	public TransferManager getTransferManager(Object authenticatedToken) throws HpcException {
		if (!(authenticatedToken instanceof HpcS3TransferManager)) {
			throw new HpcException("Invalid S3 authentication token", HpcErrorType.INVALID_REQUEST_INPUT);
		}

		return ((HpcS3TransferManager) authenticatedToken).transferManager;
	}

	/**
	 * Get S3 Provider from an authenticated token.
	 *
	 * @param authenticatedToken An authenticated token.
	 * @return A transfer manager object.
	 * @throws HpcException on invalid authentication token.
	 */
	public HpcIntegratedSystem getS3Provider(Object authenticatedToken) throws HpcException {
		if (!(authenticatedToken instanceof HpcS3TransferManager)) {
			return null;
		}

		return ((HpcS3TransferManager) authenticatedToken).s3Provider;
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	private class HpcS3TransferManager {
		private TransferManager transferManager = null;
		private HpcIntegratedSystem s3Provider = null;
	}

	/**
	 * Authenticate a 'S3 3rd Party Provider' account.
	 *
	 * @param username               The S3 account user name.
	 * @param password               The S3 account password.
	 * @param url                    The S3 3rd party provider URL.
	 * @param pathStyleAccessEnabled true if the S3 3rd Party provider supports path
	 *                               style access.
	 * @param s3Provider             The 3rd party provider.
	 * @param encryptionAlgorithm    (Optional) The encryption algorithm.
	 * @param encryptionKey          (Optional) The encryption key.
	 * @return TransferManager
	 * @throws HpcException if authentication failed
	 */
	@SuppressWarnings("deprecation")
	private Object authenticateS3Provider(String username, String password, String url, boolean pathStyleAccessEnabled,
			HpcIntegratedSystem s3Provider, String encryptionAlgorithm, String encryptionKey) throws HpcException {
		try {
			// Create the credential provider based on the configured credentials.
			BasicAWSCredentials s3ArchiveCredentials = new BasicAWSCredentials(username, password);
			AWSStaticCredentialsProvider s3ArchiveCredentialsProvider = new AWSStaticCredentialsProvider(
					s3ArchiveCredentials);
			// Setup the endpoint configuration.
			EndpointConfiguration endpointConfiguration = new EndpointConfiguration(url, null);

			// Instantiate a S3 client.
			ClientConfiguration config = new ClientConfiguration();
			config.setSocketTimeout(socketTimeout);
			config.setUseTcpKeepAlive(useTcpKeepAlive);
			config.setMaxConnections(maxConnections);
			config.setConnectionTimeout(connectionTimeout);
			config.setMaxErrorRetry(maxErrorRetries);
			config.withValidateAfterInactivityMillis(validateAfterInactivityMillis);
			if (Boolean.TRUE.equals(disableCertChecking)) {
				logger.warn("SSL certificate checking is disabled for S3 connections. This is not recommended for production environments.");
				System.setProperty("com.amazonaws.sdk.disableCertChecking", "true");
			}
			AmazonS3 s3Client = null;
			if (!StringUtils.isEmpty(encryptionAlgorithm) && !StringUtils.isEmpty(encryptionKey)) {
				s3Client = AmazonS3EncryptionClientV2Builder.standard()
						.withCryptoConfiguration(
								new CryptoConfigurationV2().withCryptoMode(CryptoMode.AuthenticatedEncryption)
										.withRangeGetMode(CryptoRangeGetMode.ALL))
						.withEncryptionMaterialsProvider(new StaticEncryptionMaterialsProvider(new EncryptionMaterials(
								new SecretKeySpec(Base64.getDecoder().decode(encryptionKey), encryptionAlgorithm))))
						.withCredentials(s3ArchiveCredentialsProvider)
						.withPathStyleAccessEnabled(pathStyleAccessEnabled)
						.withEndpointConfiguration(endpointConfiguration).withClientConfiguration(config).build();
			} else {
				s3Client = AmazonS3ClientBuilder.standard().withCredentials(s3ArchiveCredentialsProvider)
						.withPathStyleAccessEnabled(pathStyleAccessEnabled)
						.withEndpointConfiguration(endpointConfiguration).withClientConfiguration(config).build();
			}

			// Create and return the S3 transfer manager. Note that Google Storage doesn't
			// support multipart upload,
			// so we override the configured threshold w/ the max size of 5GB.
			HpcS3TransferManager s3TransferManager = new HpcS3TransferManager();
			s3TransferManager.transferManager = TransferManagerBuilder.standard().withS3Client(s3Client)
					.withAlwaysCalculateMultipartMd5(true).withMinimumUploadPartSize(minimumUploadPartSize)
					.withMultipartUploadThreshold(
							url.equalsIgnoreCase(GOOGLE_STORAGE_URL) ? FIVE_GB : multipartUploadThreshold)
					.withDisableParallelDownloads(true).withExecutorFactory(() -> executorService)
					.withShutDownThreadPools(false).build();
			s3TransferManager.s3Provider = s3Provider;
			return s3TransferManager;

		} catch (AmazonClientException e) {
			throw new HpcException("Failed to authenticate S3 provider [" + s3Provider + "] - " + e.getMessage(),
					HpcErrorType.DATA_TRANSFER_ERROR, e);
		}
	}

	/**
	 * Authenticate an AWS S3 account.
	 *
	 * @param accessKey           The AWS account access key.
	 * @param secretKey           The AWS account secret key.
	 * @param region              The AWS account region.
	 * @param encryptionAlgorithm (Optional) The encryption algorithm.
	 * @param encryptionKey       (Optional) The encryption key.
	 * @return TransferManager
	 * @throws HpcException if authentication failed
	 */
	@SuppressWarnings("deprecation")
	private Object authenticateAWS(String accessKey, String secretKey, String region, String encryptionAlgorithm,
			String encryptionKey) throws HpcException {
		try {
			// Create the credential provider based on provided S3 account.
			BasicAWSCredentials awsCredentials = new BasicAWSCredentials(accessKey, secretKey);
			AWSStaticCredentialsProvider awsCredentialsProvider = new AWSStaticCredentialsProvider(awsCredentials);

			// Instantiate a S3 client.
			AmazonS3 s3Client = null;
			if (!StringUtils.isEmpty(encryptionAlgorithm) && !StringUtils.isEmpty(encryptionKey)) {
				s3Client = AmazonS3EncryptionClientV2Builder.standard()
						.withCryptoConfiguration(
								new CryptoConfigurationV2().withCryptoMode(CryptoMode.AuthenticatedEncryption)
										.withRangeGetMode(CryptoRangeGetMode.ALL))
						.withEncryptionMaterialsProvider(new StaticEncryptionMaterialsProvider(new EncryptionMaterials(
								new SecretKeySpec(Base64.getDecoder().decode(encryptionKey), encryptionAlgorithm))))
						.withRegion(region).withCredentials(awsCredentialsProvider).build();
			} else {
				s3Client = AmazonS3ClientBuilder.standard().withRegion(region).withCredentials(awsCredentialsProvider)
						.build();
			}

			// Create and return the S3 transfer manager.
			HpcS3TransferManager s3TransferManager = new HpcS3TransferManager();
			s3TransferManager.transferManager = TransferManagerBuilder.standard().withS3Client(s3Client)
					.withAlwaysCalculateMultipartMd5(true).withMinimumUploadPartSize(minimumUploadPartSize)
					.withMultipartUploadThreshold(multipartUploadThreshold).withDisableParallelDownloads(true)
					.withExecutorFactory(() -> executorService).withShutDownThreadPools(false).build();
			s3TransferManager.s3Provider = HpcIntegratedSystem.AWS;
			return s3TransferManager;

		} catch (AmazonClientException e) {
			throw new HpcException("Failed to authenticate S3 account in region [" + region + "] - " + e.getMessage(),
					HpcErrorType.INVALID_REQUEST_INPUT, e);
		}
	}
}
