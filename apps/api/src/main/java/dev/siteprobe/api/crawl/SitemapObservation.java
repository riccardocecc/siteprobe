package dev.siteprobe.api.crawl;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SitemapObservation(
		UUID observationId,
		UUID parentObservationId,
		SitemapDiscoverySource discoverySource,
		String requestedUrl,
		String finalUrl,
		UUID httpObservationId,
		SitemapStatus status,
		SitemapDocumentKind documentKind,
		int nestingDepth,
		boolean parseValid,
		boolean bodyTruncated,
		String errorCode,
		Instant observedAt,
		List<SitemapEntryObservation> entries) {

	public SitemapObservation {
		entries = List.copyOf(entries);
	}

	public enum SitemapDiscoverySource {
		ROBOTS,
		DEFAULT,
		INDEX
	}

	public enum SitemapStatus {
		AVAILABLE,
		UNAVAILABLE,
		UNREACHABLE,
		INVALID,
		SKIPPED_SCOPE,
		SKIPPED_BUDGET
	}

	public enum SitemapDocumentKind {
		URLSET,
		INDEX
	}

	public enum SitemapEntryType {
		URL,
		SITEMAP
	}

	public enum SitemapEntryStatus {
		ACCEPTED,
		DUPLICATE,
		SKIPPED_SCOPE,
		SKIPPED_INVALID,
		SKIPPED_BUDGET,
		SKIPPED_NESTING
	}

	public record SitemapEntryObservation(
			SitemapEntryType entryType,
			String location,
			String lastModified,
			String normalizedKey,
			SitemapEntryStatus status,
			String reason) {
	}
}
