/**
 * HpcInvestigatorNameCache.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.service.impl;

import java.util.Collections;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import gov.nih.nci.hpc.dao.HpcInvestigatorDAO;
import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.investigator.HpcInvestigatorName;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * In-memory snapshot of the HPC_INVESTIGATOR names. Loaded lazily on first use,
 * refreshed when older than the configured TTL, and reloadable on demand.
 * Readers never block on a reload in progress (they use the previous snapshot
 * reference), and a failed reload keeps serving the last good snapshot.
 */
public class HpcInvestigatorNameCache {
	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());

	@Autowired
	private HpcInvestigatorDAO investigatorDAO = null;

	// Snapshot time-to-live. Defaults to 60 minutes if the property is not set.
	@Value("${hpc.service.metadata.dataOwner.cacheTtlMinutes:60}")
	private long ttlMinutes = 60;

	private volatile Snapshot snapshot = null;

	private static final class Snapshot {
		private final List<HpcInvestigatorName> names;
		private final long loadedAtMillis;

		private Snapshot(List<HpcInvestigatorName> names, long loadedAtMillis) {
			this.names = names;
			this.loadedAtMillis = loadedAtMillis;
		}
	}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	/**
	 * Get the investigator names. Loads (or reloads, if expired) as needed.
	 *
	 * @return The investigator names.
	 * @throws HpcException If no snapshot is available and loading failed.
	 */
	public List<HpcInvestigatorName> getNames() throws HpcException {
		Snapshot current = snapshot;
		if (current == null || System.currentTimeMillis() - current.loadedAtMillis > ttlMinutes * 60_000L) {
			reloadIfOlderThan(ttlMinutes * 60_000L);
			current = snapshot;
		}
		if (current == null) {
			throw new HpcException("Unable to validate data owner: investigators are unavailable",
					HpcErrorType.DATABASE_ERROR);
		}
		return current.names;
	}

	/**
	 * Reload the snapshot unconditionally. If it fails, the previous snapshot (if
	 * any) is kept.
	 *
	 * @return true if the snapshot was reloaded.
	 */
	public boolean reload() {
		return reloadIfOlderThan(0);
	}

	/**
	 * Reload the snapshot if it is older than the given age (used to rate-limit
	 * reload-on-miss). If it fails, the previous snapshot (if any) is kept.
	 *
	 * @param minAgeMillis The minimal age of the current snapshot to trigger a
	 *                     reload.
	 * @return true if the snapshot was reloaded.
	 */
	public synchronized boolean reloadIfOlderThan(long minAgeMillis) {
		Snapshot current = snapshot;
		long now = System.currentTimeMillis();
		if (current != null && now - current.loadedAtMillis < minAgeMillis) {
			return false;
		}

		try {
			List<HpcInvestigatorName> names = investigatorDAO.getAllInvestigatorNames();
			snapshot = new Snapshot(
					names == null ? Collections.<HpcInvestigatorName>emptyList()
							: Collections.unmodifiableList(names),
					now);
			return true;

		} catch (HpcException e) {
			logger.error("Failed to load investigator names" + (current != null ? " - using previous snapshot" : ""),
					e);
			return false;
		}
	}
}
