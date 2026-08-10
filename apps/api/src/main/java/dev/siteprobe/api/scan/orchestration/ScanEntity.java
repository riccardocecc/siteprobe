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

import dev.siteprobe.api.scan.domain.ScanConfig;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.scan.domain.ScanProfile;
import dev.siteprobe.api.scan.domain.ScanStatus;

@Entity
@Table(name = "scan")
public class ScanEntity {

	@Id
	private UUID id;

	@Column(name = "requested_url", nullable = false)
	private String requestedUrl;

	@Column(name = "normalized_url")
	private String normalizedUrl;

	@Column(name = "target_host_hash", length = 64)
	private String targetHostHash;

	@Enumerated(EnumType.STRING)
	@Column(name = "profile", nullable = false, length = 16)
	private ScanProfile profile;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 32)
	private ScanStatus status;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "config", nullable = false, columnDefinition = "jsonb")
	private Map<String, Object> config;

	@Column(name = "cancel_token_hash", nullable = false, length = 64)
	private String cancelTokenHash;

	@Column(name = "ruleset_version", nullable = false, length = 64)
	private String rulesetVersion;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "started_at")
	private Instant startedAt;

	@Column(name = "completed_at")
	private Instant completedAt;

	@Column(name = "deadline_at", nullable = false)
	private Instant deadlineAt;

	@Column(name = "cancel_requested_at")
	private Instant cancelRequestedAt;

	@Column(name = "error_code", length = 80)
	private String errorCode;

	@Column(name = "error_message", length = 500)
	private String errorMessage;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	protected ScanEntity() {
	}

	static ScanEntity queued(
			ScanId scanId,
			String requestedUrl,
			ScanConfig scanConfig,
			String cancelTokenHash,
			String rulesetVersion,
			Instant createdAt,
			Instant deadlineAt) {
		ScanEntity entity = new ScanEntity();
		entity.id = scanId.value();
		entity.requestedUrl = requestedUrl;
		entity.profile = scanConfig.profile();
		entity.status = ScanStatus.QUEUED;
		entity.config = configMap(scanConfig);
		entity.cancelTokenHash = cancelTokenHash;
		entity.rulesetVersion = rulesetVersion;
		entity.createdAt = createdAt;
		entity.deadlineAt = deadlineAt;
		return entity;
	}

	private static Map<String, Object> configMap(ScanConfig config) {
		Map<String, Object> values = new HashMap<>();
		values.put("maxPages", config.maxPages());
		values.put("maxDepth", config.maxDepth());
		values.put("respectRobots", config.respectRobots());
		values.put("includeSubdomains", config.includeSubdomains());
		values.put("browserPageBudget", config.browserPageBudget());
		values.put("lighthousePageBudget", config.lighthousePageBudget());
		values.put("locale", config.locale());
		values.put("viewport", config.viewport().name());
		return values;
	}

	void markValidating(Instant now) {
		if (status == ScanStatus.QUEUED) {
			status = ScanStatus.VALIDATING;
			startedAt = now;
		}
	}

	void markCompleted(String normalizedUrl, String targetHostHash, boolean partial, Instant now) {
		if (cancelRequestedAt != null || status == ScanStatus.CANCELLED) {
			throw new ScanCancelledException(id);
		}
		this.normalizedUrl = normalizedUrl;
		this.targetHostHash = targetHostHash;
		status = partial ? ScanStatus.PARTIAL : ScanStatus.COMPLETED;
		completedAt = now;
		errorCode = null;
		errorMessage = null;
	}

	void markConsolidating() {
		if (cancelRequestedAt != null || status == ScanStatus.CANCELLED) {
			throw new ScanCancelledException(id);
		}
		if (status == ScanStatus.VALIDATING || status == ScanStatus.CRAWLING) {
			status = ScanStatus.CONSOLIDATING;
		}
	}

	void markCrawling() {
		if (cancelRequestedAt != null || status == ScanStatus.CANCELLED) {
			throw new ScanCancelledException(id);
		}
		if (status == ScanStatus.VALIDATING) {
			status = ScanStatus.CRAWLING;
		}
	}

	void markFailed(String code, String message, Instant now) {
		if (status == ScanStatus.CANCELLED) {
			return;
		}
		status = ScanStatus.FAILED;
		completedAt = now;
		errorCode = code;
		errorMessage = truncate(message, 500);
	}

	void requestCancellation(Instant now) {
		if (status.isTerminal()) {
			throw new ScanAlreadyTerminalException(new ScanId(id), status);
		}
		cancelRequestedAt = now;
		status = ScanStatus.CANCELLED;
		completedAt = now;
		errorCode = "CANCELLED";
		errorMessage = "The scan was cancelled by the requester.";
	}

	void markCancelled(Instant now) {
		cancelRequestedAt = now;
		status = ScanStatus.CANCELLED;
		completedAt = now;
		errorCode = "CANCELLED";
		errorMessage = "The scan execution was cancelled.";
	}

	boolean cancellationRequested() {
		return cancelRequestedAt != null || status == ScanStatus.CANCELLED;
	}

	private static String truncate(String value, int maxLength) {
		if (value == null || value.length() <= maxLength) {
			return value;
		}
		return value.substring(0, maxLength);
	}

	public ScanId scanId() {
		return new ScanId(id);
	}

	public String requestedUrl() {
		return requestedUrl;
	}

	public ScanStatus status() {
		return status;
	}

	public String cancelTokenHash() {
		return cancelTokenHash;
	}

	public Instant deadlineAt() {
		return deadlineAt;
	}

	public String normalizedUrl() {
		return normalizedUrl;
	}

	public String errorCode() {
		return errorCode;
	}

	public String errorMessage() {
		return errorMessage;
	}

	public ScanProfile profile() {
		return profile;
	}

	public Instant createdAt() {
		return createdAt;
	}

	public Instant completedAt() {
		return completedAt;
	}

	int maxPages() {
		return ((Number) config.get("maxPages")).intValue();
	}

	int maxDepth() {
		return ((Number) config.get("maxDepth")).intValue();
	}

	boolean includeSubdomains() {
		return Boolean.TRUE.equals(config.get("includeSubdomains"));
	}

	boolean respectRobots() {
		return Boolean.TRUE.equals(config.get("respectRobots"));
	}
}
