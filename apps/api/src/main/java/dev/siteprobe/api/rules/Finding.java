package dev.siteprobe.api.rules;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import dev.siteprobe.api.scan.domain.ScanId;

/**
 * A versioned rule conclusion derived from observations. Findings reference
 * evidence; they are not themselves raw observations.
 */
public record Finding(
		UUID findingId,
		ScanId scanId,
		String ruleId,
		Classification classification,
		Severity severity,
		List<UUID> evidenceObservationIds) {

	public Finding {
		Objects.requireNonNull(findingId, "findingId must not be null");
		Objects.requireNonNull(scanId, "scanId must not be null");
		Objects.requireNonNull(ruleId, "ruleId must not be null");
		Objects.requireNonNull(classification, "classification must not be null");
		Objects.requireNonNull(severity, "severity must not be null");
		evidenceObservationIds = List.copyOf(evidenceObservationIds);
	}

	public enum Classification {
		ERROR,
		WARNING,
		OPPORTUNITY,
		PASSED,
		MANUAL_REVIEW,
		NOT_APPLICABLE,
		EXECUTION_ERROR
	}

	public enum Severity {
		CRITICAL,
		HIGH,
		MEDIUM,
		LOW,
		INFO
	}
}
