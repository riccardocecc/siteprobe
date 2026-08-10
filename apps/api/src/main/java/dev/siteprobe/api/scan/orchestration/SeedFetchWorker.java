package dev.siteprobe.api.scan.orchestration;

import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import dev.siteprobe.api.crawl.CrawlPlan;
import dev.siteprobe.api.crawl.CrawlResult;
import dev.siteprobe.api.crawl.SiteCrawler;
import dev.siteprobe.api.evidence.persistence.FetchEvidencePersistenceService;
import dev.siteprobe.api.httpfetch.SecureFetchException;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.httpfetch.SecureHttpFetcher;

@Component
@ConditionalOnProperty(prefix = "siteprobe.worker", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SeedFetchWorker {

	private static final Logger LOGGER = LoggerFactory.getLogger(SeedFetchWorker.class);

	private final String workerId = "seed-fetch-" + UUID.randomUUID();
	private final ScanTaskClaimService claimService;
	private final ScanTaskExecutionService executionService;
	private final SecureHttpFetcher fetcher;
	private final SiteCrawler crawler;
	private final FetchEvidencePersistenceService evidencePersistenceService;
	private final ScanTaskFailureClassifier failureClassifier;

	public SeedFetchWorker(
			ScanTaskClaimService claimService,
			ScanTaskExecutionService executionService,
			SecureHttpFetcher fetcher,
			SiteCrawler crawler,
			FetchEvidencePersistenceService evidencePersistenceService,
			ScanTaskFailureClassifier failureClassifier) {
		this.claimService = claimService;
		this.executionService = executionService;
		this.fetcher = fetcher;
		this.crawler = crawler;
		this.evidencePersistenceService = evidencePersistenceService;
		this.failureClassifier = failureClassifier;
	}

	@Scheduled(
			fixedDelayString = "${siteprobe.worker.poll-interval:1s}",
			initialDelayString = "${siteprobe.worker.initial-delay:${siteprobe.worker.poll-interval:1s}}")
	public void poll() {
		runOnce();
	}

	public boolean runOnce() {
		Optional<ClaimedScanTask> candidate = claimService.claimNext(workerId);
		if (candidate.isEmpty()) {
			return false;
		}
		ClaimedScanTask task = candidate.orElseThrow();
		if (task.taskType() != ScanTaskType.SEED_VALIDATE_FETCH) {
			executionService.completeFailure(
					task.taskId(),
					TaskFailure.terminal("TASK_TYPE_UNSUPPORTED", "The worker cannot execute task type " + task.taskType() + "."));
			return true;
		}

		try {
			CrawlPlan plan = executionService.start(task.taskId());
			SecureFetchResult seedFetch = fetcher.fetch(task.scanId(), plan.requestedUrl());
			executionService.beginCrawling(task.taskId());
			CrawlResult result = crawler.crawl(task.scanId(), plan, seedFetch);
			executionService.beginConsolidation(task.taskId());
			executionService.completeSuccess(task.taskId(), result);
		}
		catch (RuntimeException exception) {
			RuntimeException effectiveFailure = persistPartialEvidence(exception);
			executionService.completeFailure(task.taskId(), failureClassifier.classify(effectiveFailure));
			LOGGER.atWarn()
				.addKeyValue("scanId", task.scanId())
				.addKeyValue("taskId", task.taskId())
				.addKeyValue("attempt", task.attempt())
				.addKeyValue("failureType", effectiveFailure.getClass().getSimpleName())
				.log("Seed fetch task did not complete successfully: {}", effectiveFailure.getMessage());
		}
		return true;
	}

	private RuntimeException persistPartialEvidence(RuntimeException failure) {
		if (!(failure instanceof SecureFetchException fetchFailure)
				|| fetchFailure.partialObservations().isEmpty()) {
			return failure;
		}
		try {
			evidencePersistenceService.persistPartial(
					fetchFailure.partialObservations(),
					fetchFailure.partialTlsObservations());
			return failure;
		}
		catch (RuntimeException persistenceFailure) {
			failure.addSuppressed(persistenceFailure);
			return persistenceFailure;
		}
	}
}
