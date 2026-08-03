package dev.siteprobe.api.scan.orchestration;

import java.time.Instant;

import dev.siteprobe.api.scan.domain.ScanConfig;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.scan.domain.ScanStatus;

public record AcceptedScan(
		ScanId scanId,
		ScanStatus status,
		String cancelToken,
		ScanConfig effectiveConfig,
		Instant createdAt,
		Instant deadlineAt) {
}
