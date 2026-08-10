package dev.siteprobe.api.scan.orchestration;

import java.time.Instant;

import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.scan.domain.ScanProfile;
import dev.siteprobe.api.scan.domain.ScanStatus;

public record ScanSnapshot(
		ScanId scanId,
		ScanStatus status,
		String requestedUrl,
		String normalizedUrl,
		ScanProfile profile,
		long completedTasks,
		long plannedTasks,
		int discoveredUrls,
		int crawledPages,
		int skippedByRobots,
		int failedPages,
		String message,
		Instant createdAt,
		Instant completedAt) {
}
