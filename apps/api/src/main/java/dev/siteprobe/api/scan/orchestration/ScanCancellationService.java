package dev.siteprobe.api.scan.orchestration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.scan.domain.ScanId;

@Service
public class ScanCancellationService {

	private final ScanJpaRepository scanRepository;
	private final ScanTaskJpaRepository taskRepository;
	private final Clock clock;

	@Autowired
	public ScanCancellationService(
			ScanJpaRepository scanRepository,
			ScanTaskJpaRepository taskRepository) {
		this(scanRepository, taskRepository, Clock.systemUTC());
	}

	ScanCancellationService(
			ScanJpaRepository scanRepository,
			ScanTaskJpaRepository taskRepository,
			Clock clock) {
		this.scanRepository = scanRepository;
		this.taskRepository = taskRepository;
		this.clock = clock;
	}

	@Transactional
	public void cancel(ScanId scanId, String cancelToken) {
		ScanEntity scan = scanRepository.findById(scanId.value())
			.orElseThrow(() -> new ScanNotFoundException(scanId));
		if (!tokenMatches(scan.cancelTokenHash(), cancelToken)) {
			throw new ScanAuthorizationException();
		}
		scan.requestCancellation(clock.instant());
		taskRepository.findAllByScanId(scanId.value()).stream()
			.filter(task -> !task.status().isTerminal())
			.forEach(task -> task.cancel(clock.instant()));
	}

	private static boolean tokenMatches(String expectedHash, String token) {
		if (token == null) {
			return false;
		}
		byte[] expected = expectedHash.getBytes(StandardCharsets.US_ASCII);
		byte[] actual = ScanSubmissionService.sha256(token).getBytes(StandardCharsets.US_ASCII);
		return MessageDigest.isEqual(expected, actual);
	}
}
