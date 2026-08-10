package dev.siteprobe.api.staticanalysis;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record FindingSnapshot(
		UUID findingId,
		UUID scanId,
		UUID pageId,
		String ruleId,
		String ruleVersion,
		String rulesetVersion,
		String category,
		String classification,
		String severity,
		String confidence,
		String impact,
		String effort,
		String status,
		String titleSimple,
		String descriptionSimple,
		String titleDeveloper,
		String descriptionDeveloper,
		String recommendation,
		List<String> affectedUrls,
		Instant firstObservedAt,
		List<String> sourceEngines,
		List<String> references,
		List<String> fixTemplates,
		List<EvidenceSnapshot> evidence) {

	public record EvidenceSnapshot(
			String type,
			UUID observationId,
			String sourceUrl,
			String selector,
			String excerpt,
			boolean redacted,
			Map<String, Object> data) {
	}
}
