package dev.siteprobe.api.scan.orchestration;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.scan.domain.ScanId;

@Service
public class ScanTaskPlanner {

	private static final EnumSet<ScanTaskStatus> ACTIVE = EnumSet.of(
			ScanTaskStatus.READY,
			ScanTaskStatus.RUNNING,
			ScanTaskStatus.RETRY_WAIT);

	private final ScanTaskJpaRepository tasks;
	private final ScanJpaRepository scans;
	private final JdbcTemplate jdbc;
	private final Clock clock;

	@Autowired
	public ScanTaskPlanner(
			ScanTaskJpaRepository tasks,
			ScanJpaRepository scans,
			JdbcTemplate jdbc) {
		this(tasks, scans, jdbc, Clock.systemUTC());
	}

	ScanTaskPlanner(
			ScanTaskJpaRepository tasks,
			ScanJpaRepository scans,
			JdbcTemplate jdbc,
			Clock clock) {
		this.tasks = tasks;
		this.scans = scans;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Transactional
	public UUID enqueuePage(ScanId scanId, UUID crawlUrlId) {
		return enqueue(
				scanId,
				ScanTaskType.CRAWL_PAGE,
				"scan:" + scanId + ":crawl-page:" + crawlUrlId,
				Map.of("crawlUrlId", crawlUrlId.toString()));
	}

	@Transactional
	public UUID enqueueSiteConsolidation(ScanId scanId) {
		return enqueue(
				scanId,
				ScanTaskType.CONSISTENCY_SITE,
				"scan:" + scanId + ":crawl-site-consolidation",
				Map.of("scope", "SITE"));
	}

	@Transactional(readOnly = true)
	public boolean hasActiveCrawlWork(ScanId scanId) {
		Integer count = jdbc.queryForObject("""
				SELECT COUNT(*)
				FROM scan_task
				WHERE scan_id = ?
				  AND task_type IN ('SEED_VALIDATE_FETCH', 'CRAWL_PAGE')
				  AND status IN ('READY', 'RUNNING', 'RETRY_WAIT')
				""", Integer.class, scanId.value());
		return count != null && count > 0;
	}

	@Transactional
	public void enqueueConsolidationWhenReady(ScanId scanId) {
		if (!hasActiveCrawlWork(scanId)) {
			enqueueSiteConsolidation(scanId);
		}
	}

	private UUID enqueue(
			ScanId scanId,
			ScanTaskType type,
			String idempotencyKey,
			Map<String, Object> payload) {
		ScanEntity scan = scans.findById(scanId.value())
			.orElseThrow(() -> new IllegalStateException("Scan " + scanId + " does not exist."));
		if (tasks.existsByIdempotencyKey(idempotencyKey)) {
			return jdbc.queryForObject(
					"SELECT id FROM scan_task WHERE idempotency_key = ?",
					UUID.class,
					idempotencyKey);
		}
		Instant now = clock.instant();
		return tasks.saveAndFlush(ScanTaskEntity.create(
				scanId, type, idempotencyKey, payload, now, scan.deadlineAt())).id();
	}
}
