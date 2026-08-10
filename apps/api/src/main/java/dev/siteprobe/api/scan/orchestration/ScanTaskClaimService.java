package dev.siteprobe.api.scan.orchestration;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.configuration.WorkerProperties;
import dev.siteprobe.api.scan.domain.ScanId;

@Service
public class ScanTaskClaimService {

	private static final String CLAIM_SQL = """
			WITH candidate AS (
			    SELECT id
			    FROM scan_task
			    WHERE deadline_at > ?
			      AND (
			        (status IN ('READY', 'RETRY_WAIT') AND available_at <= ?)
			        OR (status = 'RUNNING' AND started_at <= ? AND attempt + 1 < ?)
			      )
			    ORDER BY available_at, created_at
			    FOR UPDATE SKIP LOCKED
			    LIMIT 1
			)
			UPDATE scan_task task
			SET status = 'RUNNING',
			    attempt = CASE WHEN task.status = 'RUNNING' THEN task.attempt + 1 ELSE task.attempt END,
			    started_at = ?,
			    completed_at = NULL,
			    worker_id = ?,
			    updated_at = ?,
			    version = task.version + 1
			FROM candidate
			WHERE task.id = candidate.id
			RETURNING task.id, task.scan_id, task.task_type, task.attempt, task.deadline_at
			""";
	private static final String CLAIM_FOR_SCAN_SQL = """
			WITH candidate AS (
			    SELECT id
			    FROM scan_task
			    WHERE scan_id = ?
			      AND deadline_at > ?
			      AND (
			        (status IN ('READY', 'RETRY_WAIT') AND available_at <= ?)
			        OR (status = 'RUNNING' AND started_at <= ? AND attempt + 1 < ?)
			      )
			    ORDER BY available_at, created_at
			    FOR UPDATE SKIP LOCKED
			    LIMIT 1
			)
			UPDATE scan_task task
			SET status = 'RUNNING',
			    attempt = CASE WHEN task.status = 'RUNNING' THEN task.attempt + 1 ELSE task.attempt END,
			    started_at = ?, completed_at = NULL, worker_id = ?, updated_at = ?,
			    version = task.version + 1
			FROM candidate
			WHERE task.id = candidate.id
			RETURNING task.id, task.scan_id, task.task_type, task.attempt, task.deadline_at
			""";

	private final JdbcTemplate jdbcTemplate;
	private final WorkerProperties properties;
	private final Clock clock;

	@Autowired
	public ScanTaskClaimService(JdbcTemplate jdbcTemplate, WorkerProperties properties) {
		this(jdbcTemplate, properties, Clock.systemUTC());
	}

	ScanTaskClaimService(JdbcTemplate jdbcTemplate, WorkerProperties properties, Clock clock) {
		this.jdbcTemplate = jdbcTemplate;
		this.properties = properties;
		this.clock = clock;
	}

	@Transactional
	public Optional<ClaimedScanTask> claimNext(String workerId) {
		Instant now = clock.instant();
		reapExpiredTasks(now);
		Instant leaseExpiredBefore = now.minus(properties.leaseTimeout());
		List<ClaimedScanTask> claimed = jdbcTemplate.query(
				CLAIM_SQL,
				(rs, rowNumber) -> new ClaimedScanTask(
						rs.getObject("id", UUID.class),
						new ScanId(rs.getObject("scan_id", UUID.class)),
						ScanTaskType.valueOf(rs.getString("task_type")),
						rs.getInt("attempt"),
						rs.getTimestamp("deadline_at").toInstant()),
				Timestamp.from(now),
				Timestamp.from(now),
				Timestamp.from(leaseExpiredBefore),
				properties.maxAttempts(),
				Timestamp.from(now),
				workerId,
				Timestamp.from(now));
		return claimed.stream().findFirst();
	}

	@Transactional
	public Optional<ClaimedScanTask> claimNextForScan(String workerId, ScanId scanId) {
		Instant now = clock.instant();
		reapExpiredTasks(now);
		Instant leaseExpiredBefore = now.minus(properties.leaseTimeout());
		List<ClaimedScanTask> claimed = jdbcTemplate.query(
				CLAIM_FOR_SCAN_SQL,
				(rs, rowNumber) -> new ClaimedScanTask(
						rs.getObject("id", UUID.class),
						new ScanId(rs.getObject("scan_id", UUID.class)),
						ScanTaskType.valueOf(rs.getString("task_type")),
						rs.getInt("attempt"),
						rs.getTimestamp("deadline_at").toInstant()),
				scanId.value(),
				Timestamp.from(now),
				Timestamp.from(now),
				Timestamp.from(leaseExpiredBefore),
				properties.maxAttempts(),
				Timestamp.from(now),
				workerId,
				Timestamp.from(now));
		return claimed.stream().findFirst();
	}

	private void reapExpiredTasks(Instant now) {
		Instant leaseExpiredBefore = now.minus(properties.leaseTimeout());
		List<UUID> failedScanIds = jdbcTemplate.query(
				"""
				UPDATE scan_task
				SET status = 'FAILED', completed_at = ?, updated_at = ?, worker_id = NULL,
				    error_code = CASE WHEN deadline_at <= ? THEN 'SCAN_DEADLINE_EXCEEDED' ELSE 'WORKER_LEASE_EXHAUSTED' END,
				    error_message = CASE WHEN deadline_at <= ? THEN 'The scan deadline expired before task completion.' ELSE 'The worker lease expired and the retry budget was exhausted.' END,
				    version = version + 1
				WHERE status IN ('READY', 'RETRY_WAIT', 'RUNNING')
				  AND (deadline_at <= ? OR (status = 'RUNNING' AND started_at <= ? AND attempt + 1 >= ?))
				RETURNING scan_id
				""",
				(rs, rowNumber) -> rs.getObject("scan_id", UUID.class),
				Timestamp.from(now),
				Timestamp.from(now),
				Timestamp.from(now),
				Timestamp.from(now),
				Timestamp.from(now),
				Timestamp.from(leaseExpiredBefore),
				properties.maxAttempts());

		for (UUID scanId : failedScanIds) {
			jdbcTemplate.update(
					"""
					UPDATE scan
					SET status = 'FAILED', completed_at = ?, error_code = 'TASK_EXPIRED',
					    error_message = 'The asynchronous task expired before completion.', version = version + 1
					WHERE id = ? AND status NOT IN ('COMPLETED', 'PARTIAL', 'FAILED', 'CANCELLED')
					""",
					Timestamp.from(now),
					scanId);
		}
	}
}
