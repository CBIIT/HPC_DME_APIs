/**
 * HpcDataOwnerResolver.java
 *
 * <p>
 * Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>
 * Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.service.impl;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import gov.nih.nci.hpc.domain.error.HpcErrorType;
import gov.nih.nci.hpc.domain.investigator.HpcInvestigatorName;
import gov.nih.nci.hpc.exception.HpcException;

/**
 * Resolves a user provided data owner name to the canonical "Last, First" name
 * of a registered investigator (HPC_INVESTIGATOR table).
 *
 * <p>
 * Matching is done against known investigators (never by guessing where the
 * first name ends and the last name begins), is case/accent/punctuation
 * insensitive, and tolerates middle names/initials and generational suffixes or
 * credentials in the input. Bare initials and typos are not accepted.
 */
public class HpcDataOwnerResolver {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// Minimal age of the investigators snapshot to reload it on a lookup miss.
	private static final long RELOAD_ON_MISS_MIN_AGE_MILLIS = 60_000L;

	// ---------------------------------------------------------------------//
	// Instance members
	// ---------------------------------------------------------------------//

	@Autowired
	private HpcInvestigatorNameCache investigatorNameCache = null;

	// Suffixes / credentials that are stripped from the user input.
	@Value("${hpc.service.metadata.dataOwner.ignoredNameTokens:jr,sr,ii,iii,iv,phd,md,dr,mph}")
	private String ignoredNameTokensStr = "jr,sr,ii,iii,iv,phd,md,dr,mph";

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	/**
	 * Resolve a data owner name to the canonical "Last, First" name of an active
	 * investigator.
	 *
	 * @param value The user provided name.
	 * @return The canonical name, as stored for the investigator.
	 * @throws HpcException If the name does not match an active investigator, or
	 *                      matches more than one distinct canonical name.
	 */
	public String resolve(String value) throws HpcException {
		return resolve(value, null);
	}

	/**
	 * Resolve a data owner name to the canonical "Last, First" name of an active
	 * investigator. An inactive investigator (no longer with NCI) is rejected,
	 * unless the name resolves to the data owner that is already set (so legacy
	 * data of a departed investigator can still be edited, even if the name is
	 * re-submitted in a different format).
	 *
	 * @param value         The user provided name.
	 * @param existingValue The data owner currently set (can be null).
	 * @return The canonical name, as stored for the investigator.
	 * @throws HpcException If the name does not match an active investigator, or
	 *                      matches more than one distinct canonical name.
	 */
	public String resolve(String value, String existingValue) throws HpcException {
		Set<String> ignored = new HashSet<>();
		for (String token : StringUtils.split(ignoredNameTokensStr, ',')) {
			ignored.add(token.trim().toLowerCase(Locale.ROOT));
		}

		Set<String> candidates = match(value, investigators(true), ignored);
		if (candidates.isEmpty() && investigatorNameCache.reloadIfOlderThan(RELOAD_ON_MISS_MIN_AGE_MILLIS)) {
			// Maybe an investigator was just added or re-activated. Reload and try once
			// more.
			candidates = match(value, investigators(true), ignored);
		}

		if (candidates.isEmpty()) {
			Set<String> inactiveCandidates = match(value, investigators(false), ignored);
			if (inactiveCandidates.size() == 1 && inactiveCandidates.contains(existingValue)) {
				// Unchanged owner (only the format differs).
				return existingValue;
			}
			if (!inactiveCandidates.isEmpty()) {
				throw new HpcException("Invalid metadata value for attribute data_owner: '" + value
						+ "'. The investigator is no longer active.", HpcErrorType.INVALID_REQUEST_INPUT);
			}
			throw new HpcException("Invalid metadata value for attribute data_owner: '" + value
					+ "'. The value must be the name of a registered investigator, in the form 'Last, First'.",
					HpcErrorType.INVALID_REQUEST_INPUT);
		}
		if (candidates.size() > 1) {
			throw new HpcException("Metadata value for attribute data_owner matches more than one investigator name: '"
					+ value + "'. Please provide the full name as 'Last, First'.", HpcErrorType.INVALID_REQUEST_INPUT);
		}
		return candidates.iterator().next();
	}

	// ---------------------------------------------------------------------//
	// Helper Methods
	// ---------------------------------------------------------------------//

	/**
	 * Get the active or inactive investigators.
	 *
	 * @param active True to get the active investigators, false for the inactive.
	 * @return The investigators.
	 * @throws HpcException If the investigators are unavailable.
	 */
	private List<HpcInvestigatorName> investigators(boolean active) throws HpcException {
		List<HpcInvestigatorName> result = new ArrayList<>();
		for (HpcInvestigatorName investigator : investigatorNameCache.getNames()) {
			if (investigator.getActive() == active) {
				result.add(investigator);
			}
		}
		return result;
	}

	/**
	 * Find the canonical names of the investigators matching the input. Package
	 * visible for unit testing.
	 *
	 * @param value         The user input.
	 * @param investigators The investigators.
	 * @param ignored       Lower-case name tokens to strip from the input.
	 * @return The distinct canonical names matched by the first matching tier.
	 */
	static Set<String> match(String value, List<HpcInvestigatorName> investigators, Set<String> ignored) {
		Set<String> none = Collections.emptySet();
		if (StringUtils.isBlank(value)) {
			return none;
		}

		// Parse the input into comma-separated parts of normalized tokens.
		List<List<String>> parts = new ArrayList<>();
		for (String part : value.split(",", -1)) {
			List<String> tokens = tokenize(part);
			tokens.removeAll(ignored);
			if (!tokens.isEmpty()) {
				parts.add(tokens);
			}
		}
		if (parts.isEmpty() || parts.size() > 2) {
			return none;
		}
		List<String> all = new ArrayList<>();
		for (List<String> part : parts) {
			all.addAll(part);
		}
		List<String> sortedAll = new ArrayList<>(all);
		Collections.sort(sortedAll);

		// Name variants of all investigators: {canonical, first tokens, last tokens}.
		List<Variant> variants = new ArrayList<>();
		for (HpcInvestigatorName investigator : investigators) {
			String canonical = canonicalName(investigator);
			if (canonical == null) {
				continue;
			}
			addVariant(variants, canonical, investigator.getFirstName(), investigator.getLastName());
			addVariant(variants, canonical, investigator.getAdFirstName(), investigator.getAdLastName());
		}

		// Tier 1: exact name tokens; honor "Last, First" when both comma parts remain.
		Set<String> result = new LinkedHashSet<>();
		for (Variant v : variants) {
			List<String> sortedName = new ArrayList<>(v.first);
			sortedName.addAll(v.last);
			Collections.sort(sortedName);
			if (sortedName.equals(sortedAll) && (parts.size() == 1
					|| (parts.get(0).equals(v.last) && parts.get(1).equals(v.first)))) {
				result.add(v.canonical);
			}
		}
		if (!result.isEmpty()) {
			return result;
		}

		// Tier 2: "Last, First [middle...]".
		if (parts.size() == 2) {
			for (Variant v : variants) {
				if (parts.get(0).equals(v.last) && startsWith(parts.get(1), v.first)) {
					result.add(v.canonical);
				}
			}
			return result;
		}

		// Tier 3: no comma. "First [middle...] Last" or "Last First [middle...]".
		for (Variant v : variants) {
			List<String> tokens = parts.get(0);
			int n = v.first.size() + v.last.size();
			if (tokens.size() > n && ((startsWith(tokens, v.first) && endsWith(tokens, v.last))
					|| startsWith(tokens, concat(v.last, v.first)))) {
				result.add(v.canonical);
			}
		}
		return result;
	}

	/** An investigator name variant. */
	private static final class Variant {
		private final String canonical;
		private final List<String> first;
		private final List<String> last;

		private Variant(String canonical, List<String> first, List<String> last) {
			this.canonical = canonical;
			this.first = first;
			this.last = last;
		}
	}

	private static void addVariant(List<Variant> variants, String canonical, String first, String last) {
		if (StringUtils.isBlank(first) || StringUtils.isBlank(last)) {
			return;
		}
		List<String> f = tokenize(first);
		List<String> l = tokenize(last);
		if (!f.isEmpty() && !l.isEmpty()) {
			variants.add(new Variant(canonical, f, l));
		}
	}

	/**
	 * The canonical name of an investigator: "AD_LAST_NAME, AD_FIRST_NAME" if the
	 * AD names are populated, else "LAST_NAME, FIRST_NAME".
	 */
	static String canonicalName(HpcInvestigatorName investigator) {
		if (StringUtils.isNotBlank(investigator.getAdFirstName())
				&& StringUtils.isNotBlank(investigator.getAdLastName())) {
			return investigator.getAdLastName().trim() + ", " + investigator.getAdFirstName().trim();
		}
		if (StringUtils.isNotBlank(investigator.getFirstName()) && StringUtils.isNotBlank(investigator.getLastName())) {
			return investigator.getLastName().trim() + ", " + investigator.getFirstName().trim();
		}
		return null;
	}

	/**
	 * Normalize and split a name into tokens: strip accents, lower-case, remove
	 * apostrophes, treat periods and whitespace as separators. Hyphens are kept
	 * (a hyphenated surname is a single token).
	 */
	static List<String> tokenize(String name) {
		String s = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
		s = s.toLowerCase(Locale.ROOT).replaceAll("['’`]", "").replace('.', ' ');
		List<String> tokens = new ArrayList<>();
		for (String token : s.trim().split("\\s+")) {
			if (!token.isEmpty()) {
				tokens.add(token);
			}
		}
		return tokens;
	}

	private static boolean startsWith(List<String> tokens, List<String> prefix) {
		return tokens.size() >= prefix.size() && tokens.subList(0, prefix.size()).equals(prefix);
	}

	private static boolean endsWith(List<String> tokens, List<String> suffix) {
		return tokens.size() >= suffix.size()
				&& tokens.subList(tokens.size() - suffix.size(), tokens.size()).equals(suffix);
	}

	private static List<String> concat(List<String> a, List<String> b) {
		List<String> result = new ArrayList<>(a);
		result.addAll(b);
		return result;
	}
}
