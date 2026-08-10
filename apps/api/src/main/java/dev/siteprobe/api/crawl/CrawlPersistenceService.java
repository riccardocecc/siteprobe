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
		for (RobotsObservation observation : result.robotsObservations()) {
			jdbc.update("""
					INSERT INTO robots_observation (
					  id, scan_id, origin, requested_url, final_url, http_observation_id,
					  status, parse_valid, applied_user_agent, error_code, observed_at, created_at
					) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
					""", observation.observationId(), scanId.value(), observation.origin(),
					observation.requestedUrl(), observation.finalUrl(), observation.httpObservationId(),
					observation.status().name(), observation.parseValid(), observation.appliedUserAgent(),
					observation.errorCode(), Timestamp.from(observation.observedAt()), Timestamp.from(now));
			for (int index = 0; index < observation.sitemapUrls().size(); index++) {
				jdbc.update("""
						INSERT INTO robots_sitemap_directive (
						  robots_observation_id, directive_index, sitemap_url
						) VALUES (?, ?, ?)
						""", observation.observationId(), index, observation.sitemapUrls().get(index));
			}
		}

		for (SitemapObservation observation : result.sitemapObservations()) {
			jdbc.update("""
					INSERT INTO sitemap_observation (
					  id, scan_id, parent_observation_id, discovery_source,
					  requested_url, final_url, http_observation_id, status,
					  document_kind, nesting_depth, parse_valid, body_truncated,
					  entry_count, error_code, observed_at, created_at
					) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
					""", observation.observationId(), scanId.value(), observation.parentObservationId(),
					observation.discoverySource().name(), observation.requestedUrl(), observation.finalUrl(),
					observation.httpObservationId(), observation.status().name(),
					observation.documentKind() == null ? null : observation.documentKind().name(),
					observation.nestingDepth(), observation.parseValid(), observation.bodyTruncated(),
					observation.entries().size(), observation.errorCode(),
					Timestamp.from(observation.observedAt()), Timestamp.from(now));
			for (int index = 0; index < observation.entries().size(); index++) {
				SitemapObservation.SitemapEntryObservation entry = observation.entries().get(index);
				jdbc.update("""
						INSERT INTO sitemap_entry (
						  sitemap_observation_id, entry_index, entry_type, location,
						  last_modified, normalized_key, status, reason
						) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
						""", observation.observationId(), index, entry.entryType().name(),
					entry.location(), entry.lastModified(), entry.normalizedKey(),
					entry.status().name(), entry.reason());
			}
		}

		for (CrawlResult.CrawlUrl url : result.urls()) {
			RobotsDecision robots = url.robotsDecision();
			jdbc.update("""
					INSERT INTO crawl_url (
					  id, scan_id, requested_url, normalized_key, depth, source_type,
					  discovered_from_page_id, status, page_id, reason,
					  robots_observation_id, robots_allowed, robots_user_agent, robots_rule,
					  sitemap_observation_id, created_at, updated_at
					) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
					""", url.crawlUrlId(), scanId.value(), url.requestedUrl(), url.normalizedKey(),
					url.depth(), url.sourceType().name(), url.discoveredFromPageId(), url.status().name(),
					url.pageId(), url.reason(),
					robots == null ? null : robots.observationId(),
					robots == null ? null : robots.allowed(),
					robots == null ? null : robots.matchedUserAgent(),
					robots == null ? null : robots.matchedDirective(),
					url.sitemapObservationId(),
					Timestamp.from(now), Timestamp.from(now));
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
