package dev.siteprobe.api.scan.orchestration;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import dev.siteprobe.api.crawl.CrawlPlan;
import dev.siteprobe.api.crawl.CrawlSiteAnalysisService;
import dev.siteprobe.api.crawl.DurableCrawlCoordinator;
import dev.siteprobe.api.evidence.persistence.FetchEvidencePersistenceService;
import dev.siteprobe.api.httpfetch.SecureFetchException;

@Component
@ConditionalOnProperty(prefix = "siteprobe.worker", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SeedFetchWorker {

	private static final Logger LOGGER = LoggerFactory.getLogger(SeedFetchWorker.class);
	private static final int MAX_FOLLOW_UP_TASKS = 2_100;

	private final String workerId = "crawl-worker-" + UUID.randomUUID();
	private final ScanTaskClaimService claimService;
	private final ScanTaskExecutionService executionService;
	private final ScanTaskPlanner taskPlanner;
	private final DurableCrawlCoordinator crawler;
	private final CrawlSiteAnalysisService siteAnalysis;
	private final FetchEvidencePersistenceService evidencePersistenceService;
	private final ScanTaskFailureClassifier failureClassifier;

	public SeedFetchWorker(
			ScanTaskClaimService claimService,
			ScanTaskExecutionService executionService,
			ScanTaskPlanner taskPlanner,
			DurableCrawlCoordinator crawler,
			CrawlSiteAnalysisService siteAnalysis,
			FetchEvidencePersistenceService evidencePersistenceService,
			ScanTaskFailureClassifier failureClassifier) {
		this.claimService = claimService;
		this.executionService = executionService;
		this.taskPlanner = taskPlanner;
		this.crawler = crawler;
		this.siteAnalysis = siteAnalysis;
		this.evidencePersistenceService = evidencePersistenceService;
		this.failureClassifier = failureClassifier;
	}

	@Scheduled(
			fixedDelayString = "${siteprobe.worker.poll-interval:1s}",
			initialDelayString = "${siteprobe.worker.initial-delay:${siteprobe.worker.poll-interval:1s}}")
	public void poll() {
		runOnce();
	}

	/**
	 * Claims one scan and drains only the immediately available follow-up tasks for
	 * that scan. Every page is still committed and leased as an independent task,
	 * so a process stop resumes from the durable frontier instead of restarting it.
	 */
	public boolean runOnce() {
		Optional<ClaimedScanTask> candidate = claimService.claimNext(workerId);
		if (candidate.isEmpty()) {
			return false;
		}
		ClaimedScanTask task = candidate.orElseThrow();
		if (!execute(task)) {
			return true;
		}
		for (int count = 0; count < MAX_FOLLOW_UP_TASKS; count++) {
			Optional<ClaimedScanTask> followUp = claimService.claimNextForScan(workerId, task.scanId());
			if (followUp.isEmpty() || !execute(followUp.orElseThrow())) {
				break;
			}
		}
		return true;
	}

	private boolean execute(ClaimedScanTask task) {
		try {
			switch (task.taskType()) {
				case SEED_VALIDATE_FETCH -> executeSeed(task);
				case CRAWL_PAGE -> executePage(task);
				case CONSISTENCY_SITE -> executeSiteAnalysis(task);
				default -> throw new IllegalStateException(
						"The crawl worker cannot execute task type " + task.taskType() + ".");
			}
			return true;
		}
		catch (RuntimeException exception) {
			RuntimeException effectiveFailure = persistPartialEvidence(exception);
			executionService.completeFailure(task.taskId(), failureClassifier.classify(effectiveFailure));
			if (task.taskType() == ScanTaskType.CRAWL_PAGE) {
				taskPlanner.enqueueConsolidationWhenReady(task.scanId());
			}
			LOGGER.atWarn()
				.addKeyValue("scanId", task.scanId())
				.addKeyValue("taskId", task.taskId())
				.addKeyValue("taskType", task.taskType())
				.addKeyValue("attempt", task.attempt())
				.addKeyValue("failureType", effectiveFailure.getClass().getSimpleName())
				.log("Crawl task did not complete successfully: {}", effectiveFailure.getMessage());
			return task.taskType() == ScanTaskType.CRAWL_PAGE;
		}
	}

	private void executeSeed(ClaimedScanTask task) {
		CrawlPlan plan = executionService.start(task.taskId());
		crawler.executeSeed(task.scanId(), plan);
		executionService.beginCrawling(task.taskId());
		executionService.completeTask(task.taskId());
		taskPlanner.enqueueConsolidationWhenReady(task.scanId());
	}

	private void executePage(ClaimedScanTask task) {
		executionService.assertRunnable(task.taskId());
		Map<String, Object> payload = executionService.payload(task.taskId());
		Object rawCrawlUrlId = payload.get("crawlUrlId");
		if (!(rawCrawlUrlId instanceof String value)) {
			throw new IllegalStateException("CRAWL_PAGE task payload has no crawlUrlId.");
		}
		crawler.executePage(task.scanId(), UUID.fromString(value));
		executionService.completeTask(task.taskId());
		taskPlanner.enqueueConsolidationWhenReady(task.scanId());
	}

	private void executeSiteAnalysis(ClaimedScanTask task) {
		executionService.assertRunnable(task.taskId());
		executionService.beginConsolidation(task.taskId());
		siteAnalysis.analyzeAndPersist(task.scanId());
		executionService.completeCrawl(task.taskId());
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
