/**
 * HpcDataManagementRestServiceImpl.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.ws.rs.impl;

import static gov.nih.nci.hpc.util.HpcUtil.toNormalizedPath;

import jakarta.ws.rs.core.Response;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Calendar;
import java.util.TimeZone;

import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import gov.nih.nci.hpc.bus.HpcDataMigrationBusService;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.dto.datamigration.HpcBulkMigrationRequestDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMetadataMigrationRequestDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationRequestDTO;
import gov.nih.nci.hpc.dto.datamigration.HpcMigrationResponseDTO;
import gov.nih.nci.hpc.exception.HpcException;
import gov.nih.nci.hpc.ws.rs.HpcDataMigrationRestService;

/**
 * HPC Data Management REST Service Implementation.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public class HpcDataMigrationRestServiceImpl extends HpcRestServiceImpl implements HpcDataMigrationRestService {
	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	// The Data Management Business Service instance.
	@Autowired
	private HpcDataMigrationBusService dataMigrationBusService = null;
	private final Logger logger = LoggerFactory.getLogger(getClass());

	// ---------------------------------------------------------------------//
	// constructors
	// ---------------------------------------------------------------------//

	/** Constructor for Spring Dependency Injection. */
	private HpcDataMigrationRestServiceImpl() {
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	// ---------------------------------------------------------------------//
	// HpcDataMigrationRestService Interface Implementation
	// ---------------------------------------------------------------------//

	@Override
	public Response getMigrationTaskSummary(Integer page, Integer pageSize, String scope, String userId, String type,
			String statusOrResult, String configurationId, String createdFrom, String createdTo, String summaryFilter) {
		long started = System.nanoTime();
		int requestedPage = page != null ? page : 1;
		int requestedPageSize = pageSize != null ? pageSize : 200;
		try {
			var summary = dataMigrationBusService.getMigrationTaskSummary(requestedPage, requestedPageSize, scope,
					userId, type, statusOrResult, configurationId, parseDate(createdFrom), parseDate(createdTo),
					summaryFilter);
			logger.info("Migration task summary retrieved: scope={}, page={}, pageSize={}, count={}, durationMs={}",
					scope, requestedPage, requestedPageSize, summary.getTotalCount(),
					(System.nanoTime() - started) / 1_000_000);
			return okResponse(summary, false);
		} catch (HpcException e) {
			logger.error("Failed to retrieve migration task summary: scope={}, page={}, pageSize={}, errorType={}, "
							+ "durationMs={}",
					scope, requestedPage, requestedPageSize, e.getErrorType(),
					(System.nanoTime() - started) / 1_000_000);
			return errorResponse(e);
		}
	}

	@Override
	public Response getMigrationTaskDetail(String taskId, Integer page, Integer pageSize, String scope) {
		try {
			var detail = dataMigrationBusService.getMigrationTaskDetail(taskId, page != null ? page : 1,
					pageSize != null ? pageSize : 200, scope);
			if (detail == null) {
				return Response.status(Response.Status.NOT_FOUND).build();
			}
			return okResponse(detail, false);
		} catch (HpcException e) {
			logger.error("Failed to retrieve migration task detail: errorType={}", e.getErrorType(), e);
			return errorResponse(e);
		}
	}

	@Override
	public Response migrateDataObject(String path, HpcMigrationRequestDTO migrationRequest) {
		HpcMigrationResponseDTO migrationResponse = null;
		try {
			migrationResponse = dataMigrationBusService.migrateDataObject(toNormalizedPath(path), migrationRequest,
					false);

		} catch (HpcException e) {
			return errorResponse(e);
		}

		return okResponse(migrationResponse, false);
	}

	@Override
	public Response migrateCollection(String path, HpcMigrationRequestDTO migrationRequest) {
		HpcMigrationResponseDTO migrationResponse = null;
		try {
			migrationResponse = dataMigrationBusService.migrateCollection(toNormalizedPath(path), migrationRequest,
					false);

		} catch (HpcException e) {
			return errorResponse(e);
		}

		return okResponse(migrationResponse, false);
	}

	@Override
	public Response migrateDataObjectsOrCollections(HpcBulkMigrationRequestDTO migrationRequest) {
		HpcMigrationResponseDTO migrationResponse = null;
		try {
			migrationResponse = dataMigrationBusService.migrateDataObjectsOrCollections(migrationRequest);

		} catch (HpcException e) {
			return errorResponse(e);
		}

		return okResponse(migrationResponse, false);
	}

	@Override
	public Response retryDataObjectMigrationTask(String taskId) {
		HpcMigrationResponseDTO migrationResponse = null;
		try {
			migrationResponse = dataMigrationBusService.retryDataObjectMigrationTask(taskId);

		} catch (HpcException e) {
			return errorResponse(e);
		}

		return okResponse(migrationResponse, false);
	}

	@Override
	public Response retryCollectionMigrationTask(String taskId, Boolean failedItemsOnly) {
		HpcMigrationResponseDTO migrationResponse = null;
		try {
			migrationResponse = dataMigrationBusService.retryCollectionMigrationTask(taskId, failedItemsOnly);

		} catch (HpcException e) {
			return errorResponse(e);
		}

		return okResponse(migrationResponse, false);
	}

	@Override
	public Response retryDataObjectsOrCollectionsMigrationTask(String taskId, Boolean failedItemsOnly) {
		HpcMigrationResponseDTO migrationResponse = null;
		try {
			migrationResponse = dataMigrationBusService.retryDataObjectsOrCollectionsMigrationTask(taskId,
					failedItemsOnly);

		} catch (HpcException e) {
			return errorResponse(e);
		}

		return okResponse(migrationResponse, false);
	}
	
	@Override
	public Response migrateMetadata(HpcMetadataMigrationRequestDTO metadataMigrationRequest) {
		HpcMigrationResponseDTO migrationResponse = null;
		try {
			migrationResponse = dataMigrationBusService.migrateMetadata(metadataMigrationRequest);

		} catch (HpcException e) {
			return errorResponse(e);
		}

		return okResponse(migrationResponse, false);
	}

	@Override
	public Response processAutoTiering(String configurationId) {
		HpcMigrationResponseDTO migrationResponse = null;
		try {
			migrationResponse = dataMigrationBusService.processAutoTiering(configurationId);

		} catch (HpcException e) {
			return errorResponse(e);
		}

		return okResponse(migrationResponse, false);
	}

	/**
	 * Parse a date string into a Calendar object. The method first attempts to parse the string as an OffsetDateTime. 
	 * If that fails, it tries to parse it as a LocalDate and sets the time to the start of the day in UTC. 
	 * If both parsing attempts fail, it throws an HpcException indicating that the input is invalid.
	 * 
	 * @param value
	 * @return A Calendar object representing the parsed date, or null if the input is null or blank.
	 * @throws HpcException
	 */
	private Calendar parseDate(String value) throws HpcException {
	  if (value == null || value.isBlank()) {
	    return null;
	  }
	  try {
	    Instant instant;
	    try {
	      instant = OffsetDateTime.parse(value).toInstant();
	    } catch (DateTimeParseException e) {
	      instant = LocalDate.parse(value).atStartOfDay().toInstant(ZoneOffset.UTC);
	    }
	    Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone(ZoneOffset.UTC));
	    calendar.setTimeInMillis(instant.toEpochMilli());
	    return calendar;
	  } catch (DateTimeParseException e) {
	    throw new HpcException("Invalid migration task date: " + value, HpcErrorType.INVALID_REQUEST_INPUT, e);
	  }
	}
}
