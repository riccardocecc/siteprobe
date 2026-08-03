package dev.siteprobe.api.scan.orchestration;

import java.util.EnumSet;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.scan.domain.ScanStatus;

@Service
public class ScanQueryService {

	private static final EnumSet<ScanTaskStatus> TERMINAL_TASK_STATUSES = EnumSet.of(
			ScanTaskStatus.SUCCEEDED,
			ScanTaskStatus.FAILED,
			ScanTaskStatus.CANCELLED);

	private final ScanJpaRepository scanRepository;
	private final ScanTaskJpaRepository taskRepository;

	public ScanQueryService(
			ScanJpaRepository scanRepository,
			ScanTaskJpaRepository taskRepository) {
		this.scanRepository = scanRepository;
		this.taskRepository = taskRepository;
	}

	@Transactional(readOnly = true)
	public ScanSnapshot get(ScanId scanId) {
		ScanEntity scan = scanRepository.findById(scanId.value())
			.orElseThrow(() -> new ScanNotFoundException(scanId));
		long plannedTasks = taskRepository.countByScanId(scanId.value());
		long completedTasks = taskRepository.countByScanIdAndStatusIn(
				scanId.value(),
				TERMINAL_TASK_STATUSES);
		return new ScanSnapshot(
				scan.scanId(),
				scan.status(),
				scan.requestedUrl(),
				scan.normalizedUrl(),
				scan.profile(),
				completedTasks,
				plannedTasks,
				scan.normalizedUrl() == null ? 0 : 1,
				scan.status() == ScanStatus.FAILED ? 1 : 0,
				message(scan),
				scan.createdAt(),
				scan.completedAt());
	}

	private static String message(ScanEntity scan) {
		if (scan.errorMessage() != null) {
			return truncate(scan.errorMessage());
		}
		return switch (scan.status()) {
			case QUEUED -> "Waiting for an available worker.";
			case VALIDATING -> "Validating and fetching the seed URL.";
			case CONSOLIDATING -> "Parsing static HTML and evaluating rules.";
			case COMPLETED -> "The scan completed successfully.";
			case CANCELLED -> "The scan was cancelled.";
			default -> null;
		};
	}

	private static String truncate(String value) {
		return value.length() <= 240 ? value : value.substring(0, 240);
	}
}
