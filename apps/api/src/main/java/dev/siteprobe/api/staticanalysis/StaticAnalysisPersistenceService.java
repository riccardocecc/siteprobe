package dev.siteprobe.api.staticanalysis;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.observations.dom.StaticDomObservation;
import dev.siteprobe.api.rules.EvaluatedFinding;
import dev.siteprobe.api.scan.domain.ScanId;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
public class StaticAnalysisPersistenceService {

	private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };
	private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() { };

	private final JdbcTemplate jdbc;
	private final ObjectMapper objectMapper;

	public StaticAnalysisPersistenceService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
		this.jdbc = jdbc;
		this.objectMapper = objectMapper;
	}

	@Transactional
	public void persist(
			UUID pageId,
			String requestedUrl,
			UUID httpObservationId,
			StaticDomObservation dom,
			List<EvaluatedFinding> findings,
			int depth,
			String sourceType) {
		Instant now = Instant.now();
		jdbc.update("""
				INSERT INTO page (
				  id, scan_id, http_observation_id, requested_url, final_url, depth,
				  source_type, status, created_at, completed_at
				) VALUES (?, ?, ?, ?, ?, ?, ?, 'COMPLETED', ?, ?)
				""", pageId, dom.scanId().value(), httpObservationId, requestedUrl,
				dom.url().toString(), depth, sourceType, Timestamp.from(now), Timestamp.from(now));

		Map<String, Object> facts = new java.util.LinkedHashMap<>();
		facts.put("metaDescriptionPresent", dom.metaDescription() != null);
		facts.put("metaDescription", dom.metaDescription() == null ? "" : dom.metaDescription());
		facts.put("canonicalCount", dom.canonicalUrls().size());
		facts.put("canonicalUrls", dom.canonicalUrls());
		facts.put("h1TextSha256", dom.h1TextSha256() == null ? "" : dom.h1TextSha256());
		facts.put("contentSimHash", dom.contentSimHash());
		facts.put("fragmentHashes", dom.fragmentHashes());
		facts.put("metaRobots", dom.metaRobots() == null ? "" : dom.metaRobots());
		facts.put("viewport", dom.viewport() == null ? "" : dom.viewport());
		facts.put("missingAltCount", dom.imagesMissingAlt().size());
		facts.put("missingImageDimensionsCount", dom.imagesMissingDimensions().size());
		facts.put("blockingHeadScriptCount", dom.blockingHeadScripts().size());
		facts.put("mixedContentCount", dom.mixedContent().size());
		jdbc.update("""
				INSERT INTO dom_observation (
				  id, scan_id, page_id, http_observation_id, kind, url, observed_at,
				  document_sha256, title, language, element_count, heading_count, h1_count,
				  link_count, image_count, form_count, script_count, facts
				) VALUES (?, ?, ?, ?, 'STATIC', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
				""", dom.observationId(), dom.scanId().value(), pageId, httpObservationId,
				dom.url().toString(), Timestamp.from(dom.observedAt()), dom.documentSha256(), dom.title(), dom.language(),
				dom.elementCount(), dom.headingCount(), dom.h1Count(), dom.linkCount(), dom.imageCount(),
				dom.formCount(), dom.scriptCount(), json(facts));

		for (EvaluatedFinding finding : findings) {
			persistFinding(finding, now, "STATIC_RULE_ENGINE");
		}
	}

	@Transactional
	public void persistSiteFindings(List<EvaluatedFinding> findings) {
		Instant now = Instant.now();
		for (EvaluatedFinding finding : findings) {
			persistFinding(finding, now, "CRAWL_SITE_ANALYZER");
		}
	}

	private void persistFinding(EvaluatedFinding finding, Instant now, String sourceEngine) {
		jdbc.update("""
				INSERT INTO finding (
				  id, scan_id, page_id, rule_id, rule_version, ruleset_version, category,
				  classification, severity, confidence, impact, effort, status, fingerprint,
				  title_simple, description_simple, title_developer, description_developer,
				  recommendation, affected_url, first_observed_at, source_engines, reference_urls,
				  fix_templates, created_at
				) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, ?, ?, ?, ?,
				  CAST(? AS jsonb), CAST(? AS jsonb), CAST(? AS jsonb), ?)
				""", finding.findingId(), finding.scanId().value(), finding.pageId(), finding.ruleId(),
				finding.ruleVersion(), finding.rulesetVersion(), finding.category().name(),
				finding.classification().name(), finding.severity().name(), finding.confidence().name(),
				finding.impact().name(), finding.effort().name(), finding.fingerprint(),
				finding.titleSimple(), finding.descriptionSimple(), finding.titleDeveloper(),
				finding.descriptionDeveloper(), finding.recommendation(), finding.affectedUrl(),
				Timestamp.from(finding.firstObservedAt()), json(List.of(sourceEngine)),
				json(finding.references()), json(finding.fixTemplates()), Timestamp.from(now));

		for (int index = 0; index < finding.evidence().size(); index++) {
			EvaluatedFinding.Evidence evidence = finding.evidence().get(index);
			jdbc.update("""
					INSERT INTO finding_evidence (
					  id, finding_id, evidence_index, evidence_type, observation_id, source_url,
					  selector, excerpt, redacted, data
					) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
					""", UUID.randomUUID(), finding.findingId(), index, evidence.type().name(),
					evidence.observationId(), evidence.sourceUrl(), evidence.selector(), evidence.excerpt(),
					evidence.redacted(), json(evidence.data()));
		}
	}

	@Transactional(readOnly = true)
	public FindingPage find(
			ScanId scanId, String category, String classification, String severity,
			int limit, int offset) {
		StringBuilder where = new StringBuilder(" WHERE scan_id = ?");
		List<Object> arguments = new java.util.ArrayList<>();
		arguments.add(scanId.value());
		appendFilter(where, arguments, "category", category);
		appendFilter(where, arguments, "classification", classification);
		appendFilter(where, arguments, "severity", severity);
		Long total = jdbc.queryForObject("SELECT COUNT(*) FROM finding" + where, Long.class, arguments.toArray());
		List<Object> pageArguments = new java.util.ArrayList<>(arguments);
		pageArguments.add(limit);
		pageArguments.add(offset);
		List<FindingSnapshot> items = jdbc.query("""
				SELECT *, source_engines::text AS engines_json, reference_urls::text AS references_json,
				       fix_templates::text AS fixes_json
				FROM finding
				""" + where + " ORDER BY category, rule_id LIMIT ? OFFSET ?", (resultSet, rowNumber) -> {
			UUID findingId = resultSet.getObject("id", UUID.class);
			return new FindingSnapshot(
				findingId,
				resultSet.getObject("scan_id", UUID.class),
				resultSet.getObject("page_id", UUID.class),
				resultSet.getString("rule_id"),
				resultSet.getString("rule_version"),
				resultSet.getString("ruleset_version"),
				resultSet.getString("category"),
				resultSet.getString("classification"),
				resultSet.getString("severity"),
				resultSet.getString("confidence"),
				resultSet.getString("impact"),
				resultSet.getString("effort"),
				resultSet.getString("status"),
				resultSet.getString("title_simple"),
				resultSet.getString("description_simple"),
				resultSet.getString("title_developer"),
				resultSet.getString("description_developer"),
				resultSet.getString("recommendation"),
				List.of(resultSet.getString("affected_url")),
				resultSet.getTimestamp("first_observed_at").toInstant(),
				strings(resultSet.getString("engines_json")),
				strings(resultSet.getString("references_json")),
				strings(resultSet.getString("fixes_json")),
				evidence(findingId));
		}, pageArguments.toArray());
		return new FindingPage(total == null ? 0 : total, items);
	}

	private List<FindingSnapshot.EvidenceSnapshot> evidence(UUID findingId) {
		return jdbc.query("""
				SELECT evidence_type, observation_id, source_url, selector, excerpt, redacted,
				       data::text AS evidence_data
				FROM finding_evidence WHERE finding_id = ? ORDER BY evidence_index
				""", (resultSet, rowNumber) -> new FindingSnapshot.EvidenceSnapshot(
				resultSet.getString("evidence_type"),
				resultSet.getObject("observation_id", UUID.class),
				resultSet.getString("source_url"), resultSet.getString("selector"),
				resultSet.getString("excerpt"), resultSet.getBoolean("redacted"),
				map(resultSet.getString("evidence_data"))), findingId);
	}

	private static void appendFilter(
			StringBuilder where, List<Object> arguments, String column, String value) {
		if (value != null) {
			where.append(" AND ").append(column).append(" = ?");
			arguments.add(value);
		}
	}

	private String json(Object value) {
		try {
			return objectMapper.writeValueAsString(value);
		}
		catch (JacksonException exception) {
			throw new IllegalStateException("Static analysis JSON could not be encoded.", exception);
		}
	}

	private Map<String, Object> map(String value) {
		try {
			return objectMapper.readValue(value, MAP_TYPE);
		}
		catch (JacksonException exception) {
			throw new IllegalStateException("Finding evidence JSON could not be decoded.", exception);
		}
	}

	private List<String> strings(String value) {
		try {
			return objectMapper.readValue(value, STRING_LIST_TYPE);
		}
		catch (JacksonException exception) {
			throw new IllegalStateException("Finding string list JSON could not be decoded.", exception);
		}
	}
}
