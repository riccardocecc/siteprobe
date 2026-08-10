package dev.siteprobe.api.crawl;

import java.util.List;
import java.util.UUID;

import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.observations.tls.TlsObservation;

public record CrawlResult(
		SecureFetchResult seedFetch,
		List<CrawledPage> pages,
		List<CrawlUrl> urls,
		List<CrawlLink> links,
		List<PartialFetchEvidence> partialEvidence,
		List<RobotsObservation> robotsObservations,
		List<SitemapObservation> sitemapObservations,
		boolean robotsIncomplete,
		boolean sitemapIncomplete) {

	public CrawlResult {
		pages = List.copyOf(pages);
		urls = List.copyOf(urls);
		links = List.copyOf(links);
		partialEvidence = List.copyOf(partialEvidence);
		robotsObservations = List.copyOf(robotsObservations);
		sitemapObservations = List.copyOf(sitemapObservations);
	}

	public int failedPages() {
		return (int) urls.stream().filter(url -> url.status() == CrawlUrlStatus.FAILED).count();
	}

	public boolean incomplete() {
		return failedPages() > 0 || robotsIncomplete || sitemapIncomplete;
	}

	public record CrawledPage(
			UUID pageId,
			String requestedUrl,
			String normalizedKey,
			int depth,
			CrawlSourceType sourceType,
			UUID discoveredFromPageId,
			SecureFetchResult fetchResult) {
	}

	public record CrawlUrl(
			UUID crawlUrlId,
			String requestedUrl,
			String normalizedKey,
			int depth,
			CrawlSourceType sourceType,
			UUID discoveredFromPageId,
			CrawlUrlStatus status,
			UUID pageId,
			String reason,
			RobotsDecision robotsDecision,
			UUID sitemapObservationId) {
	}

	public record CrawlLink(
			UUID linkId,
			UUID sourcePageId,
			String targetUrl,
			String normalizedTargetKey,
			UUID resolvedPageId,
			String rel,
			String anchorTextHash,
			int position,
			boolean followable,
			CrawlLinkStatus status) {
	}

	public record PartialFetchEvidence(
			List<HttpExchangeObservation> httpObservations,
			List<TlsObservation> tlsObservations) {

		public PartialFetchEvidence {
			httpObservations = List.copyOf(httpObservations);
			tlsObservations = List.copyOf(tlsObservations);
		}
	}

	public enum CrawlSourceType {
		SEED,
		LINK,
		SITEMAP
	}

	public enum CrawlUrlStatus {
		FETCHED,
		FAILED,
		SKIPPED_SCOPE,
		SKIPPED_DEPTH,
		SKIPPED_BUDGET,
		SKIPPED_NOFOLLOW,
		SKIPPED_TRAP,
		SKIPPED_ROBOTS,
		SKIPPED_CONTENT_TYPE
	}

	public enum CrawlLinkStatus {
		RESOLVED,
		FAILED,
		SKIPPED_SCOPE,
		SKIPPED_DEPTH,
		SKIPPED_BUDGET,
		SKIPPED_NOFOLLOW,
		SKIPPED_TRAP,
		SKIPPED_ROBOTS,
		SKIPPED_CONTENT_TYPE,
		INVALID
	}
}
