package dev.siteprobe.api.scan.orchestration;

import java.util.EnumSet;

import org.springframework.jdbc.core.JdbcTemplate;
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
	private final JdbcTemplate jdbc;

	public ScanQueryService(
			ScanJpaRepository scanRepository,
			ScanTaskJpaRepository taskRepository,
			JdbcTemplate jdbc) {
		this.scanRepository = scanRepository;
		this.taskRepository = taskRepository;
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public ScanSnapshot get(ScanId scanId) {
		ScanEntity scan = scanRepository.findById(scanId.value())
			.orElseThrow(() -> new ScanNotFoundException(scanId));
		long plannedTasks = taskRepository.countByScanId(scanId.value());
		long completedTasks = taskRepository.countByScanIdAndStatusIn(
				scanId.value(),
				TERMINAL_TASK_STATUSES);
		Coverage coverage = jdbc.queryForObject("""
				SELECT
				  (SELECT COUNT(*) FROM crawl_url WHERE scan_id = ?) AS discovered_urls,
				  (SELECT COUNT(*) FROM page WHERE scan_id = ? AND status = 'COMPLETED') AS crawled_pages,
				  (SELECT COUNT(*) FROM crawl_url WHERE scan_id = ? AND status = 'SKIPPED_ROBOTS') AS skipped_by_robots,
				  (SELECT COUNT(*) FROM crawl_url WHERE scan_id = ? AND status = 'FAILED') AS failed_pages
				""", (resultSet, rowNumber) -> new Coverage(
					resultSet.getInt("discovered_urls"),
					resultSet.getInt("crawled_pages"),
					resultSet.getInt("skipped_by_robots"),
					resultSet.getInt("failed_pages")),
				scanId.value(), scanId.value(), scanId.value(), scanId.value());
		return new ScanSnapshot(
				scan.scanId(),
				scan.status(),
				scan.requestedUrl(),
				scan.normalizedUrl(),
				scan.profile(),
				completedTasks,
				plannedTasks,
				coverage.discoveredUrls(),
				coverage.crawledPages(),
				coverage.skippedByRobots(),
				coverage.failedPages() + (scan.status() == ScanStatus.FAILED ? 1 : 0),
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
			case DISCOVERING -> "Discovering crawl targets.";
			case CRAWLING -> "Fetching and analyzing pages within the crawl budget.";
			case CONSOLIDATING -> "Parsing static HTML and evaluating rules.";
			case COMPLETED -> "The scan completed successfully.";
			case PARTIAL -> "The scan completed with one or more page failures.";
			case CANCELLED -> "The scan was cancelled.";
			default -> null;
		};
	}

	private static String truncate(String value) {
		return value.length() <= 240 ? value : value.substring(0, 240);
	}

	private record Coverage(
			int discoveredUrls,
			int crawledPages,
			int skippedByRobots,
			int failedPages) {
	}
}
