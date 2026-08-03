package dev.siteprobe.api.scan.orchestration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Autowired;

import dev.siteprobe.api.configuration.SiteProbeProperties;
import dev.siteprobe.api.scan.domain.ScanConfig;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.scan.domain.ScanStatus;

@Service
public class ScanSubmissionService {

	private static final int MAX_REQUESTED_URL_LENGTH = 4096;

	private final ScanJpaRepository scanRepository;
	private final ScanTaskJpaRepository taskRepository;
	private final SiteProbeProperties properties;
	private final SecureRandom secureRandom;
	private final Clock clock;

	@Autowired
	public ScanSubmissionService(
			ScanJpaRepository scanRepository,
			ScanTaskJpaRepository taskRepository,
			SiteProbeProperties properties) {
		this(scanRepository, taskRepository, properties, new SecureRandom(), Clock.systemUTC());
	}

	ScanSubmissionService(
			ScanJpaRepository scanRepository,
			ScanTaskJpaRepository taskRepository,
			SiteProbeProperties properties,
			SecureRandom secureRandom,
			Clock clock) {
		this.scanRepository = scanRepository;
		this.taskRepository = taskRepository;
		this.properties = properties;
		this.secureRandom = secureRandom;
		this.clock = clock;
	}

	@Transactional
	public AcceptedScan submit(String requestedUrl, ScanConfig config) {
		validate(requestedUrl, config);
		Instant now = clock.instant();
		Instant deadlineAt = now.plus(properties.scan().deadlineHard());
		ScanId scanId = ScanId.create();
		String cancelToken = createCancelToken();

		scanRepository.save(ScanEntity.queued(
				scanId,
				requestedUrl,
				config,
				sha256(cancelToken),
				properties.rulesetVersion(),
				now,
				deadlineAt));
		taskRepository.save(ScanTaskEntity.seedFetch(scanId, requestedUrl, now, deadlineAt));

		return new AcceptedScan(
				scanId,
				ScanStatus.QUEUED,
				cancelToken,
				config,
				now,
				deadlineAt);
	}

	private void validate(String requestedUrl, ScanConfig config) {
		if (requestedUrl == null || requestedUrl.isBlank()) {
			throw new ScanSubmissionException("TARGET_URL_REQUIRED", "The target URL is required.");
		}
		if (requestedUrl.length() > MAX_REQUESTED_URL_LENGTH) {
			throw new ScanSubmissionException("TARGET_URL_TOO_LONG", "The target URL is too long.");
		}
		Objects.requireNonNull(config, "config must not be null");
		if (config.maxPages() > properties.scan().maxPagesHard()
				|| config.maxDepth() > properties.scan().maxDepthHard()
				|| config.browserPageBudget() > properties.browser().maxPagesPerScan()
				|| config.lighthousePageBudget() > properties.lighthouse().maxPagesPerScan()) {
			throw new ScanSubmissionException(
					"SCAN_LIMIT_EXCEEDED",
					"The requested scan configuration exceeds a hard limit.");
		}
	}

	private String createCancelToken() {
		byte[] bytes = new byte[32];
		secureRandom.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	static String sha256(String value) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
				.digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available", exception);
		}
	}
}
