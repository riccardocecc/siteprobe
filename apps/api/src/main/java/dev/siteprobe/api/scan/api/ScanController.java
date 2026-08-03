package dev.siteprobe.api.scan.api;

import java.net.URI;
import java.time.Duration;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.siteprobe.api.scan.api.ScanApiModels.CreateScanRequest;
import dev.siteprobe.api.scan.api.ScanApiModels.CreateScanResponse;
import dev.siteprobe.api.scan.api.ScanApiModels.EffectiveLimits;
import dev.siteprobe.api.scan.api.ScanApiModels.ScanCoverage;
import dev.siteprobe.api.scan.api.ScanApiModels.ScanProgress;
import dev.siteprobe.api.scan.api.ScanApiModels.ScanStatusResponse;
import dev.siteprobe.api.scan.api.ScanApiModels.ScanTarget;
import dev.siteprobe.api.scan.domain.ScanConfig;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.scan.domain.ScanStatus;
import dev.siteprobe.api.scan.orchestration.AcceptedScan;
import dev.siteprobe.api.scan.orchestration.ScanCancellationService;
import dev.siteprobe.api.scan.orchestration.ScanQueryService;
import dev.siteprobe.api.scan.orchestration.ScanSnapshot;
import dev.siteprobe.api.scan.orchestration.ScanSubmissionService;

@Validated
@RestController
@RequestMapping("/api/v1/scans")
public class ScanController {

	private final ScanSubmissionService submissionService;
	private final ScanQueryService queryService;
	private final ScanCancellationService cancellationService;
	private final ScanConfigResolver configResolver;
	private final ScanApiUriFactory uriFactory;

	public ScanController(
			ScanSubmissionService submissionService,
			ScanQueryService queryService,
			ScanCancellationService cancellationService,
			ScanConfigResolver configResolver,
			ScanApiUriFactory uriFactory) {
		this.submissionService = submissionService;
		this.queryService = queryService;
		this.cancellationService = cancellationService;
		this.configResolver = configResolver;
		this.uriFactory = uriFactory;
	}

	@PostMapping
	public ResponseEntity<CreateScanResponse> create(@Valid @RequestBody CreateScanRequest request) {
		ScanConfig config = configResolver.resolve(request);
		AcceptedScan accepted = submissionService.submit(request.url(), config);
		String statusUrl = uriFactory.statusUrl(accepted.scanId());
		CreateScanResponse response = new CreateScanResponse(
				accepted.scanId().value(),
				accepted.status(),
				statusUrl,
				uriFactory.reportUrl(accepted.scanId()),
				accepted.cancelToken(),
				new EffectiveLimits(
						config.maxPages(),
						config.maxDepth(),
						config.browserPageBudget(),
						config.lighthousePageBudget(),
						Duration.between(accepted.createdAt(), accepted.deadlineAt()).toSeconds()));
		return ResponseEntity.accepted()
			.location(URI.create(statusUrl))
			.body(response);
	}

	@GetMapping("/{scanId}")
	public ScanStatusResponse get(@PathVariable UUID scanId) {
		ScanSnapshot snapshot = queryService.get(new ScanId(scanId));
		String reportUrl = snapshot.status() == ScanStatus.COMPLETED
				|| snapshot.status() == ScanStatus.PARTIAL
						? uriFactory.reportUrl(snapshot.scanId())
						: null;
		return new ScanStatusResponse(
				snapshot.scanId().value(),
				snapshot.status(),
				new ScanTarget(
						snapshot.requestedUrl(),
						snapshot.normalizedUrl(),
						snapshot.normalizedUrl()),
				snapshot.profile(),
				new ScanProgress(
						snapshot.status(),
						snapshot.completedTasks(),
						snapshot.plannedTasks(),
						snapshot.message()),
				new ScanCoverage(
						snapshot.discoveredUrls(),
						0,
						0,
						0,
						0,
						snapshot.failedPages()),
				reportUrl,
				snapshot.createdAt(),
				snapshot.completedAt());
	}

	@DeleteMapping("/{scanId}")
	public ResponseEntity<Void> cancel(
			@PathVariable UUID scanId,
			@RequestHeader("X-Cancel-Token") @Size(min = 32, max = 512) String cancelToken) {
		cancellationService.cancel(new ScanId(scanId), cancelToken);
		return ResponseEntity.accepted().build();
	}
}
