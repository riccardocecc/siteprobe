package dev.siteprobe.api.scan.orchestration;

import java.time.Instant;
import java.util.UUID;

import dev.siteprobe.api.scan.domain.ScanId;

public record ClaimedScanTask(
		UUID taskId,
		ScanId scanId,
		ScanTaskType taskType,
		int attempt,
		Instant deadlineAt) {
}
