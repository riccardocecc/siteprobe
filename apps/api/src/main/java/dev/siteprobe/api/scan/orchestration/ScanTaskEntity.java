package dev.siteprobe.api.scan.orchestration;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import dev.siteprobe.api.scan.domain.ScanId;

@Entity
@Table(name = "scan_task")
public class ScanTaskEntity {

	@Id
	private UUID id;

	@Column(name = "message_id", nullable = false)
	private UUID messageId;

	@Column(name = "scan_id", nullable = false)
	private UUID scanId;

	@Enumerated(EnumType.STRING)
	@Column(name = "task_type", nullable = false, length = 64)
	private ScanTaskType taskType;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 24)
	private ScanTaskStatus status;

	@Column(name = "attempt", nullable = false)
	private int attempt;

	@Column(name = "idempotency_key", nullable = false, unique = true, length = 160)
	private String idempotencyKey;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "payload", nullable = false, columnDefinition = "jsonb")
	private Map<String, Object> payload;

	@Column(name = "available_at", nullable = false)
	private Instant availableAt;

	@Column(name = "started_at")
	private Instant startedAt;

	@Column(name = "completed_at")
	private Instant completedAt;

	@Column(name = "deadline_at", nullable = false)
	private Instant deadlineAt;

	@Column(name = "worker_id", length = 128)
	private String workerId;

	@Column(name = "error_code", length = 80)
	private String errorCode;

	@Column(name = "error_message", length = 500)
	private String errorMessage;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	protected ScanTaskEntity() {
	}

	static ScanTaskEntity seedFetch(ScanId scanId, String requestedUrl, Instant now, Instant deadlineAt) {
		return create(
				scanId,
				ScanTaskType.SEED_VALIDATE_FETCH,
				"scan:" + scanId + ":seed-validate-fetch",
				Map.of("url", requestedUrl),
				now,
				deadlineAt);
	}

	static ScanTaskEntity create(
			ScanId scanId,
			ScanTaskType taskType,
			String idempotencyKey,
			Map<String, Object> payload,
			Instant now,
			Instant deadlineAt) {
		ScanTaskEntity entity = new ScanTaskEntity();
		entity.id = UUID.randomUUID();
		entity.messageId = UUID.randomUUID();
		entity.scanId = scanId.value();
		entity.taskType = taskType;
		entity.status = ScanTaskStatus.READY;
		entity.idempotencyKey = idempotencyKey;
		entity.payload = new HashMap<>(payload);
		entity.availableAt = now;
		entity.deadlineAt = deadlineAt;
		entity.createdAt = now;
		entity.updatedAt = now;
		return entity;
	}

	void succeed(Instant now) {
		status = ScanTaskStatus.SUCCEEDED;
		completedAt = now;
		updatedAt = now;
		workerId = null;
		errorCode = null;
		errorMessage = null;
	}

	void retry(String code, String message, Instant availableAt, Instant now) {
		status = ScanTaskStatus.RETRY_WAIT;
		attempt++;
		this.availableAt = availableAt;
		updatedAt = now;
		startedAt = null;
		workerId = null;
		errorCode = code;
		errorMessage = truncate(message);
	}

	void fail(String code, String message, Instant now) {
		status = ScanTaskStatus.FAILED;
		completedAt = now;
		updatedAt = now;
		workerId = null;
		errorCode = code;
		errorMessage = truncate(message);
	}

	void cancel(Instant now) {
		status = ScanTaskStatus.CANCELLED;
		completedAt = now;
		updatedAt = now;
		workerId = null;
		errorCode = "CANCELLED";
		errorMessage = "The scan was cancelled by the requester.";
	}

	private static String truncate(String message) {
		return message == null || message.length() <= 500 ? message : message.substring(0, 500);
	}

	public UUID id() {
		return id;
	}

	public ScanId scanId() {
		return new ScanId(scanId);
	}

	public ScanTaskType taskType() {
		return taskType;
	}

	public ScanTaskStatus status() {
		return status;
	}

	public int attempt() {
		return attempt;
	}

	public Instant deadlineAt() {
		return deadlineAt;
	}

	public Map<String, Object> payload() {
		return Map.copyOf(payload);
	}

	public String idempotencyKey() {
		return idempotencyKey;
	}
}
