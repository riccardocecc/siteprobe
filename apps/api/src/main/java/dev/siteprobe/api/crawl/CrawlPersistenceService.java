package dev.siteprobe.api.crawl;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.scan.domain.ScanId;

@Service
public class CrawlPersistenceService {

	private final JdbcTemplate jdbc;

	public CrawlPersistenceService(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional
	public void persist(ScanId scanId, CrawlResult result) {
		Instant now = Instant.now();
		for (CrawlResult.CrawlUrl url : result.urls()) {
			jdbc.update("""
					INSERT INTO crawl_url (
					  id, scan_id, requested_url, normalized_key, depth, source_type,
					  discovered_from_page_id, status, page_id, reason, created_at, updated_at
					) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
					""", url.crawlUrlId(), scanId.value(), url.requestedUrl(), url.normalizedKey(),
					url.depth(), url.sourceType().name(), url.discoveredFromPageId(), url.status().name(),
					url.pageId(), url.reason(), Timestamp.from(now), Timestamp.from(now));
		}

		for (CrawlResult.CrawlLink link : result.links()) {
			jdbc.update("""
					INSERT INTO link_edge (
					  id, scan_id, source_page_id, target_url, normalized_target_key,
					  resolved_page_id, rel, anchor_text_hash, position, followable, status, created_at
					) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
					""", link.linkId(), scanId.value(), link.sourcePageId(), link.targetUrl(),
					link.normalizedTargetKey(), link.resolvedPageId(), link.rel(), link.anchorTextHash(),
					link.position(), link.followable(), link.status().name(), Timestamp.from(now));
		}
	}
}
