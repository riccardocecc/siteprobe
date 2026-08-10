package dev.siteprobe.api.scan.orchestration;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import java.net.URI;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.siteprobe.api.configuration.WorkerProperties;
import dev.siteprobe.api.crawl.CrawlPersistenceService;
import dev.siteprobe.api.crawl.CrawlPlan;
import dev.siteprobe.api.crawl.CrawlResult;
import dev.siteprobe.api.evidence.persistence.FetchEvidencePersistenceService;
import dev.siteprobe.api.staticanalysis.StaticAnalysisService;

@Service
public class ScanTaskExecutionService {

	private final ScanJpaRepository scanRepository;
	private final ScanTaskJpaRepository taskRepository;
	private final FetchEvidencePersistenceService evidencePersistenceService;
	private final StaticAnalysisService staticAnalysisService;
	private final CrawlPersistenceService crawlPersistenceService;
	private final WorkerProperties properties;
	private final JdbcTemplate jdbc;
	private final Clock clock;

	@Autowired
	public ScanTaskExecutionService(
			ScanJpaRepository scanRepository,
			ScanTaskJpaRepository taskRepository,
			FetchEvidencePersistenceService evidencePersistenceService,
			StaticAnalysisService staticAnalysisService,
			CrawlPersistenceService crawlPersistenceService,
			WorkerProperties properties,
			JdbcTemplate jdbc) {
		this(scanRepository, taskRepository, evidencePersistenceService, staticAnalysisService, crawlPersistenceService,
				properties, jdbc, Clock.systemUTC());
	}

	ScanTaskExecutionService(
			ScanJpaRepository scanRepository,
			ScanTaskJpaRepository taskRepository,
			FetchEvidencePersistenceService evidencePersistenceService,
			StaticAnalysisService staticAnalysisService,
			CrawlPersistenceService crawlPersistenceService,
			WorkerProperties properties,
			JdbcTemplate jdbc,
			Clock clock) {
		this.scanRepository = scanRepository;
		this.taskRepository = taskRepository;
		this.evidencePersistenceService = evidencePersistenceService;
		this.staticAnalysisService = staticAnalysisService;
		this.crawlPersistenceService = crawlPersistenceService;
		this.properties = properties;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Map<String, Object> payload(UUID taskId) {
		return task(taskId).payload();
	}

	@Transactional
	public void assertRunnable(UUID taskId) {
		ScanTaskEntity task = task(taskId);
		ScanEntity scan = scan(task);
		if (task.status() == ScanTaskStatus.CANCELLED || scan.cancellationRequested()) {
			if (!task.status().isTerminal()) {
				task.cancel(clock.instant());
			}
			throw new ScanCancelledException(scan.scanId().value());
		}
		if (task.status() != ScanTaskStatus.RUNNING) {
			throw new IllegalStateException("Task " + taskId + " is not RUNNING.");
		}
	}

	@Transactional
	public void completeTask(UUID taskId) {
		ScanTaskEntity task = task(taskId);
		ScanEntity scan = scan(task);
		Instant now = clock.instant();
		if (scan.cancellationRequested()) {
			task.cancel(now);
			return;
		}
		if (task.status() != ScanTaskStatus.RUNNING) {
			throw new IllegalStateException("Task " + taskId + " is not RUNNING.");
		}
		task.succeed(now);
	}

	@Transactional
	public void completeCrawl(UUID taskId) {
		ScanTaskEntity task = task(taskId);
		ScanEntity scan = scan(task);
		Instant now = clock.instant();
		if (scan.cancellationRequested()) {
			task.cancel(now);
			return;
		}
		CrawlCompletion completion = jdbc.queryForObject("""
				SELECT seed.final_url,
				       state.robots_incomplete OR state.sitemap_incomplete
				         OR EXISTS (
				           SELECT 1 FROM crawl_url failed
				           WHERE failed.scan_id = state.scan_id AND failed.status = 'FAILED'
				         ) AS incomplete
				FROM crawl_scan_state state
				JOIN crawl_url seed ON seed.id = state.seed_crawl_url_id
				WHERE state.scan_id = ?
				""", (rs, row) -> new CrawlCompletion(
				rs.getString("final_url"), rs.getBoolean("incomplete")), task.scanId().value());
		if (completion == null || completion.finalUrl() == null) {
			throw new IllegalStateException("The durable crawl has no seed completion state.");
		}
		scan.markCompleted(
				completion.finalUrl(),
				ScanSubmissionService.sha256(URI.create(completion.finalUrl()).getHost()),
				completion.incomplete(), now);
		task.succeed(now);
	}

	@Transactional
	public void beginConsolidation(UUID taskId) {
		ScanTaskEntity task = task(taskId);
		if (task.status() != ScanTaskStatus.RUNNING) {
			throw new IllegalStateException("Task " + taskId + " is not RUNNING.");
		}
		scan(task).markConsolidating();
	}

	@Transactional
	public CrawlPlan start(UUID taskId) {
		ScanTaskEntity task = task(taskId);
		ScanEntity scan = scan(task);
		Instant now = clock.instant();
		if (task.status() == ScanTaskStatus.CANCELLED || scan.cancellationRequested()) {
			if (!task.status().isTerminal()) {
				task.cancel(now);
			}
			throw new ScanCancelledException(scan.scanId().value());
		}
		if (task.status() != ScanTaskStatus.RUNNING) {
			throw new IllegalStateException("Task " + taskId + " is not RUNNING.");
		}
		scan.markValidating(now);
		return new CrawlPlan(
				scan.requestedUrl(), scan.maxPages(), scan.maxDepth(),
				scan.respectRobots(), scan.includeSubdomains());
	}

	@Transactional
	public void beginCrawling(UUID taskId) {
		ScanTaskEntity task = task(taskId);
		if (task.status() != ScanTaskStatus.RUNNING) {
			throw new IllegalStateException("Task " + taskId + " is not RUNNING.");
		}
		scan(task).markCrawling();
	}

	@Transactional
	public void completeSuccess(UUID taskId, CrawlResult result) {
		ScanTaskEntity task = task(taskId);
		ScanEntity scan = scan(task);
		Instant now = clock.instant();
		if (task.status() == ScanTaskStatus.CANCELLED || scan.cancellationRequested()) {
			if (!task.status().isTerminal()) {
				task.cancel(now);
			}
			return;
		}
		if (task.status() != ScanTaskStatus.RUNNING) {
			throw new IllegalStateException("Task " + taskId + " is not RUNNING.");
		}
		for (CrawlResult.CrawledPage page : result.pages()) {
			evidencePersistenceService.persist(page.fetchResult());
			staticAnalysisService.analyzeAndPersist(page);
		}
		for (CrawlResult.PartialFetchEvidence partial : result.partialEvidence()) {
			evidencePersistenceService.persistPartial(
					partial.httpObservations(), partial.tlsObservations());
		}
		crawlPersistenceService.persist(task.scanId(), result);
		scan.markCompleted(
				result.seedFetch().finalTarget().normalizedUri().toString(),
				ScanSubmissionService.sha256(result.seedFetch().finalTarget().asciiHost()),
				result.incomplete(),
				now);
		task.succeed(now);
	}

	@Transactional
	public void completeFailure(UUID taskId, TaskFailure failure) {
		ScanTaskEntity task = task(taskId);
		ScanEntity scan = scan(task);
		Instant now = clock.instant();
		if (task.status().isTerminal()) {
			return;
		}
		if (failure.cancelled() || scan.cancellationRequested()) {
			task.cancel(now);
			scan.markCancelled(now);
			return;
		}
		if (task.taskType() == ScanTaskType.CRAWL_PAGE) {
			recordPageAttemptFailure(task, failure, now);
		}

		Duration retryDelay = retryDelay(task.attempt());
		Instant retryAt = now.plus(retryDelay);
		if (failure.retryable()
				&& task.attempt() + 1 < properties.maxAttempts()
				&& retryAt.isBefore(task.deadlineAt())) {
			task.retry(failure.code(), failure.message(), retryAt, now);
			return;
		}
		if (task.taskType() == ScanTaskType.CRAWL_PAGE) {
			task.fail(failure.code(), failure.message(), now);
			Object rawCrawlUrlId = task.payload().get("crawlUrlId");
			if (rawCrawlUrlId instanceof String value) {
				UUID crawlUrlId = UUID.fromString(value);
				jdbc.update("""
						UPDATE crawl_url SET status = 'FAILED', reason = ?, updated_at = ?
						WHERE id = ?
						""", failure.code(), java.sql.Timestamp.from(now), crawlUrlId);
				jdbc.update("""
						UPDATE link_edge SET status = 'FAILED'
						WHERE scan_id = ? AND normalized_target_key = (
						  SELECT normalized_key FROM crawl_url WHERE id = ?
						) AND status = 'PENDING'
						""", task.scanId().value(), crawlUrlId);
			}
			return;
		}
		task.fail(failure.code(), failure.message(), now);
		scan.markFailed(failure.code(), failure.message(), now);
	}

	private Duration retryDelay(int attempt) {
		long multiplier = 1L << Math.min(attempt, 30);
		Duration candidate;
		try {
			candidate = properties.initialRetryDelay().multipliedBy(multiplier);
		}
		catch (ArithmeticException exception) {
			return properties.maxRetryDelay();
		}
		return candidate.compareTo(properties.maxRetryDelay()) > 0
				? properties.maxRetryDelay()
				: candidate;
	}

	private void recordPageAttemptFailure(ScanTaskEntity task, TaskFailure failure, Instant now) {
		Object rawCrawlUrlId = task.payload().get("crawlUrlId");
		if (!(rawCrawlUrlId instanceof String value)) {
			return;
		}
		String normalizedUrl = jdbc.queryForObject(
				"SELECT normalized_key FROM crawl_url WHERE id = ?",
				String.class,
				UUID.fromString(value));
		if (normalizedUrl == null) {
			return;
		}
		URI uri = URI.create(normalizedUrl);
		String origin = uri.getScheme() + "://" + uri.getRawAuthority() + "/";
		int timeout = failure.code().contains("TIMEOUT") ? 1 : 0;
		jdbc.update("""
				INSERT INTO crawl_origin_health (
				  scan_id, origin, request_count, failure_count, timeout_count,
				  server_error_count, circuit_open, updated_at
				) VALUES (?, ?, 1, 1, ?, 0, FALSE, ?)
				ON CONFLICT (scan_id, origin) DO UPDATE SET
				  request_count = crawl_origin_health.request_count + 1,
				  failure_count = crawl_origin_health.failure_count + 1,
				  timeout_count = crawl_origin_health.timeout_count + EXCLUDED.timeout_count,
				  circuit_open = (crawl_origin_health.request_count + 1 >= 5
				    AND (crawl_origin_health.failure_count + 1
				      + crawl_origin_health.server_error_count) * 100
				      >= (crawl_origin_health.request_count + 1) * 60),
				  updated_at = EXCLUDED.updated_at
				""", task.scanId().value(), origin, timeout, java.sql.Timestamp.from(now));
	}

	private ScanTaskEntity task(UUID taskId) {
		return taskRepository.findById(taskId)
			.orElseThrow(() -> new IllegalStateException("Task " + taskId + " does not exist."));
	}

	private ScanEntity scan(ScanTaskEntity task) {
		return scanRepository.findById(task.scanId().value())
			.orElseThrow(() -> new IllegalStateException("Scan " + task.scanId() + " does not exist."));
	}

	private record CrawlCompletion(String finalUrl, boolean incomplete) {
	}
}
