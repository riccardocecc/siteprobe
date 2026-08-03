package dev.siteprobe.api.scan.orchestration;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.configuration.WorkerProperties;
import dev.siteprobe.api.evidence.persistence.FetchEvidencePersistenceService;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.staticanalysis.StaticAnalysisService;

@Service
public class ScanTaskExecutionService {

	private final ScanJpaRepository scanRepository;
	private final ScanTaskJpaRepository taskRepository;
	private final FetchEvidencePersistenceService evidencePersistenceService;
	private final StaticAnalysisService staticAnalysisService;
	private final WorkerProperties properties;
	private final Clock clock;

	@Autowired
	public ScanTaskExecutionService(
			ScanJpaRepository scanRepository,
			ScanTaskJpaRepository taskRepository,
			FetchEvidencePersistenceService evidencePersistenceService,
			StaticAnalysisService staticAnalysisService,
			WorkerProperties properties) {
		this(scanRepository, taskRepository, evidencePersistenceService, staticAnalysisService,
				properties, Clock.systemUTC());
	}

	ScanTaskExecutionService(
			ScanJpaRepository scanRepository,
			ScanTaskJpaRepository taskRepository,
			FetchEvidencePersistenceService evidencePersistenceService,
			StaticAnalysisService staticAnalysisService,
			WorkerProperties properties,
			Clock clock) {
		this.scanRepository = scanRepository;
		this.taskRepository = taskRepository;
		this.evidencePersistenceService = evidencePersistenceService;
		this.staticAnalysisService = staticAnalysisService;
		this.properties = properties;
		this.clock = clock;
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
	public String start(UUID taskId) {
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
		return scan.requestedUrl();
	}

	@Transactional
	public void completeSuccess(UUID taskId, SecureFetchResult result) {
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
		evidencePersistenceService.persist(result);
		staticAnalysisService.analyzeAndPersist(result);
		scan.markCompleted(
				result.finalTarget().normalizedUri().toString(),
				ScanSubmissionService.sha256(result.finalTarget().asciiHost()),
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

		Duration retryDelay = retryDelay(task.attempt());
		Instant retryAt = now.plus(retryDelay);
		if (failure.retryable()
				&& task.attempt() + 1 < properties.maxAttempts()
				&& retryAt.isBefore(task.deadlineAt())) {
			task.retry(failure.code(), failure.message(), retryAt, now);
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

	private ScanTaskEntity task(UUID taskId) {
		return taskRepository.findById(taskId)
			.orElseThrow(() -> new IllegalStateException("Task " + taskId + " does not exist."));
	}

	private ScanEntity scan(ScanTaskEntity task) {
		return scanRepository.findById(task.scanId().value())
			.orElseThrow(() -> new IllegalStateException("Scan " + task.scanId() + " does not exist."));
	}
}
