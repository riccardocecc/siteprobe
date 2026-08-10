package dev.siteprobe.api.crawl;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RobotsObservation(
		UUID observationId,
		String origin,
		String requestedUrl,
		String finalUrl,
		UUID httpObservationId,
		RobotsStatus status,
		boolean parseValid,
		String appliedUserAgent,
		List<String> sitemapUrls,
		String errorCode,
		Instant observedAt) {

	public RobotsObservation {
		sitemapUrls = List.copyOf(sitemapUrls);
	}

	public enum RobotsStatus {
		AVAILABLE,
		UNAVAILABLE,
		UNREACHABLE,
		INVALID
	}
}
