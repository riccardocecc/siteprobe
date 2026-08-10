package dev.siteprobe.api.rules;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import dev.siteprobe.api.observations.dom.DomNodeEvidence;
import dev.siteprobe.api.scan.domain.ScanId;

public record EvaluatedFinding(
		UUID findingId,
		ScanId scanId,
		UUID pageId,
		String ruleId,
		String ruleVersion,
		String rulesetVersion,
		Category category,
		Finding.Classification classification,
		Finding.Severity severity,
		Level confidence,
		Level impact,
		Level effort,
		String fingerprint,
		String titleSimple,
		String descriptionSimple,
		String titleDeveloper,
		String descriptionDeveloper,
		String recommendation,
		String affectedUrl,
		Instant firstObservedAt,
		List<String> references,
		List<String> fixTemplates,
		List<Evidence> evidence) {

	public EvaluatedFinding {
		Objects.requireNonNull(findingId);
		Objects.requireNonNull(scanId);
		Objects.requireNonNull(pageId);
		Objects.requireNonNull(ruleId);
		references = List.copyOf(references);
		fixTemplates = List.copyOf(fixTemplates);
		evidence = List.copyOf(evidence);
	}

	public enum Category {
		SECURITY, PERFORMANCE, ACCESSIBILITY, TECHNICAL_SEO, INFRASTRUCTURE, PRIVACY, CRAWL, CONSISTENCY
	}

	public enum Level {
		HIGH, MEDIUM, LOW
	}

	public record Evidence(
			EvidenceType type,
			UUID observationId,
			String sourceUrl,
			String selector,
			String excerpt,
			boolean redacted,
			Map<String, Object> data) {

		public Evidence {
			data = Map.copyOf(data);
		}

		public static Evidence dom(UUID observationId, String url, DomNodeEvidence node) {
			return new Evidence(EvidenceType.DOM_NODE, observationId, url,
					node.selector(), node.excerpt(), true, Map.of("kind", "STATIC"));
		}

		public static Evidence http(UUID observationId, String url, EvidenceType type, String excerpt,
				Map<String, Object> data) {
			return new Evidence(type, observationId, url, null, excerpt, true, data);
		}
	}

	public enum EvidenceType {
		HTTP_EXCHANGE, HTTP_HEADER, DOM_NODE
	}
}
