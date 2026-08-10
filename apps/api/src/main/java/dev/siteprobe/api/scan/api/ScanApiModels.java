package dev.siteprobe.api.scan.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import dev.siteprobe.api.scan.domain.ScanConfig.Viewport;
import dev.siteprobe.api.scan.domain.ScanProfile;
import dev.siteprobe.api.scan.domain.ScanStatus;

public final class ScanApiModels {

	private ScanApiModels() {
	}

	public record CreateScanRequest(
			@NotBlank @Size(max = 4096) String url,
			@NotNull ScanProfile profile,
			@Valid ScanOptions options) {
	}

	public record ScanOptions(
			@Min(1) Integer maxPages,
			@Min(0) Integer maxDepth,
			Boolean respectRobots,
			Boolean includeSubdomains,
			@Min(0) Integer browserPageBudget,
			@Min(0) Integer lighthousePageBudget,
			@Pattern(regexp = "^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$") String locale,
			Viewport viewport) {
	}

	public record CreateScanResponse(
			UUID scanId,
			ScanStatus status,
			String statusUrl,
			String reportUrl,
			String cancelToken,
			EffectiveLimits effectiveLimits) {
	}

	public record EffectiveLimits(
			int maxPages,
			int maxDepth,
			int browserPageBudget,
			int lighthousePageBudget,
			long deadlineSeconds) {
	}

	public record ScanStatusResponse(
			UUID scanId,
			ScanStatus status,
			ScanTarget target,
			ScanProfile profile,
			ScanProgress progress,
			ScanCoverage coverage,
			String reportUrl,
			Instant createdAt,
			Instant completedAt) {
	}

	public record ScanTarget(String requestedUrl, String normalizedUrl, String finalUrl) {
	}

	public record ScanProgress(
			ScanStatus stage,
			long completedTasks,
			long plannedTasks,
			String message) {
	}

	public record ScanCoverage(
			int discoveredUrls,
			int crawledPages,
			int browserPages,
			int lighthousePages,
			int skippedByRobots,
			int failedPages) {
	}

	public record FindingListResponse(UUID scanId, long total, int limit, int offset, List<FindingResponse> items) {
	}

	public record FindingResponse(
			UUID findingId,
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
			List<FindingEvidenceResponse> evidence) {
	}

	public record FindingEvidenceResponse(
			String type,
			UUID observationId,
			String sourceUrl,
			String selector,
			String excerpt,
			boolean redacted,
			java.util.Map<String, Object> data) {
	}

	public record ProblemDetails(
			String type,
			String title,
			int status,
			String code,
			String detail,
			String instance,
			String correlationId,
			List<InvalidParam> invalidParams) {
	}

	public record InvalidParam(String name, String reason) {
	}
}
