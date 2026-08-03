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
			List<EvaluatedFinding> findings) {
		Instant now = Instant.now();
		jdbc.update("""
				INSERT INTO page (
				  id, scan_id, http_observation_id, requested_url, final_url, depth,
				  source_type, status, created_at, completed_at
				) VALUES (?, ?, ?, ?, ?, 0, 'SEED', 'COMPLETED', ?, ?)
				""", pageId, dom.scanId().value(), httpObservationId, requestedUrl,
				dom.url().toString(), Timestamp.from(now), Timestamp.from(now));

		Map<String, Object> facts = Map.of(
				"metaDescriptionPresent", dom.metaDescription() != null,
				"canonicalPresent", dom.canonicalUrl() != null);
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
			persistFinding(finding, now);
		}
	}

	private void persistFinding(EvaluatedFinding finding, Instant now) {
		jdbc.update("""
				INSERT INTO finding (
				  id, scan_id, page_id, rule_id, rule_version, ruleset_version, category,
				  classification, severity, confidence, impact, effort, status, fingerprint,
				  title_simple, description_simple, title_developer, description_developer,
				  recommendation, affected_url, first_observed_at, source_engines, created_at
				) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
				""", finding.findingId(), finding.scanId().value(), finding.pageId(), finding.ruleId(),
				finding.ruleVersion(), finding.rulesetVersion(), finding.category().name(),
				finding.classification().name(), finding.severity().name(), finding.confidence().name(),
				finding.impact().name(), finding.effort().name(), finding.fingerprint(),
				finding.titleSimple(), finding.descriptionSimple(), finding.titleDeveloper(),
				finding.descriptionDeveloper(), finding.recommendation(), finding.affectedUrl(),
				Timestamp.from(finding.firstObservedAt()), json(List.of("STATIC_RULE_ENGINE")), Timestamp.from(now));

		EvaluatedFinding.Evidence evidence = finding.evidence();
		jdbc.update("""
				INSERT INTO finding_evidence (
				  id, finding_id, evidence_index, evidence_type, observation_id, source_url,
				  selector, excerpt, redacted, data
				) VALUES (?, ?, 0, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
				""", UUID.randomUUID(), finding.findingId(), evidence.type().name(),
				evidence.observationId(), evidence.sourceUrl(), evidence.selector(), evidence.excerpt(),
				evidence.redacted(), json(evidence.data()));
	}

	@Transactional(readOnly = true)
	public List<FindingSnapshot> find(
			ScanId scanId, String category, String classification, String severity) {
		return jdbc.query("""
				SELECT f.*, e.evidence_type, e.observation_id, e.source_url, e.selector,
				       e.excerpt, e.redacted, e.data::text AS evidence_data
				FROM finding f
				JOIN finding_evidence e ON e.finding_id = f.id
				WHERE f.scan_id = ?
				ORDER BY f.category, f.rule_id, e.evidence_index
				""", (resultSet, rowNumber) -> new FindingSnapshot(
				resultSet.getObject("id", UUID.class),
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
				List.of("STATIC_RULE_ENGINE"),
				new FindingSnapshot.EvidenceSnapshot(
						resultSet.getString("evidence_type"),
						resultSet.getObject("observation_id", UUID.class),
						resultSet.getString("source_url"),
						resultSet.getString("selector"),
						resultSet.getString("excerpt"),
						resultSet.getBoolean("redacted"),
						map(resultSet.getString("evidence_data")))), scanId.value()).stream()
			.filter(finding -> category == null || finding.category().equals(category))
			.filter(finding -> classification == null || finding.classification().equals(classification))
			.filter(finding -> severity == null || finding.severity().equals(severity))
			.toList();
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
}
