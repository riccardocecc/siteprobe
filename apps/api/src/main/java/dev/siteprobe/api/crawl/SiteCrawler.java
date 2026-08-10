package dev.siteprobe.api.crawl;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import dev.siteprobe.api.crawl.CrawlResult.CrawlLink;
import dev.siteprobe.api.crawl.CrawlResult.CrawlLinkStatus;
import dev.siteprobe.api.crawl.CrawlResult.CrawlSourceType;
import dev.siteprobe.api.crawl.CrawlResult.CrawlUrl;
import dev.siteprobe.api.crawl.CrawlResult.CrawlUrlStatus;
import dev.siteprobe.api.crawl.CrawlResult.CrawledPage;
import dev.siteprobe.api.crawl.CrawlResult.PartialFetchEvidence;
import dev.siteprobe.api.httpfetch.SecureFetchException;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.httpfetch.SecureHttpFetcher;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.targetsecurity.TargetPolicyException;
import dev.siteprobe.api.targetsecurity.TargetUrlPolicy;

@Component
public class SiteCrawler {

	private static final int MAX_DISCOVERED_URLS = 2_000;
	private static final int MAX_REQUESTS = 500;
	private static final long MAX_CAPTURED_BYTES = 150L * 1024 * 1024;
	private static final int MAX_QUERY_VARIANTS_PER_PATH = 3;

	private final SecureHttpFetcher fetcher;
	private final TargetUrlPolicy targetPolicy;
	private final StaticLinkExtractor linkExtractor;

	public SiteCrawler(
			SecureHttpFetcher fetcher,
			TargetUrlPolicy targetPolicy,
			StaticLinkExtractor linkExtractor) {
		this.fetcher = fetcher;
		this.targetPolicy = targetPolicy;
		this.linkExtractor = linkExtractor;
	}

	public CrawlResult crawl(ScanId scanId, CrawlPlan plan, SecureFetchResult seedFetch) {
		URI seedIdentity = targetPolicy.normalizeForIdentity(plan.requestedUrl());
		Set<String> scopeHosts = new HashSet<>();
		scopeHosts.add(normalizedHost(seedIdentity));
		scopeHosts.add(seedFetch.finalTarget().asciiHost().toLowerCase(Locale.ROOT));

		Map<String, Candidate> candidates = new LinkedHashMap<>();
		Map<String, Candidate> fetchedAliases = new HashMap<>();
		ArrayDeque<Candidate> frontier = new ArrayDeque<>();
		Map<String, Integer> queryVariants = new HashMap<>();
		List<CrawledPage> pages = new ArrayList<>();
		List<PendingLink> pendingLinks = new ArrayList<>();
		List<PartialFetchEvidence> partialEvidence = new ArrayList<>();

		Candidate seed = new Candidate(
				UUID.randomUUID(), seedIdentity.toString(), seedIdentity.toString(), 0,
				CrawlSourceType.SEED, null);
		candidates.put(seed.normalizedKey, seed);
		frontier.add(seed);
		registerQueryVariant(seedIdentity, queryVariants);

		int requestCount = 0;
		long capturedBytes = 0;
		while (!frontier.isEmpty()) {
			Candidate candidate = frontier.removeFirst();
			if (candidates.get(candidate.normalizedKey) != candidate) {
				continue;
			}
			if (pages.size() >= plan.maxPages()
					|| requestCount >= MAX_REQUESTS
					|| capturedBytes >= MAX_CAPTURED_BYTES) {
				candidate.skip(CrawlUrlStatus.SKIPPED_BUDGET, "The crawl budget was reached.");
				continue;
			}

			SecureFetchResult fetchResult;
			try {
				fetchResult = candidate.sourceType == CrawlSourceType.SEED
						? seedFetch
						: fetcher.fetch(scanId, candidate.requestedUrl);
			}
			catch (RuntimeException exception) {
				candidate.fail(failureCode(exception));
				if (exception instanceof SecureFetchException fetchFailure
						&& !fetchFailure.partialObservations().isEmpty()) {
					partialEvidence.add(new PartialFetchEvidence(
							fetchFailure.partialObservations(), fetchFailure.partialTlsObservations()));
				}
				continue;
			}

			requestCount += fetchResult.observations().size();
			capturedBytes += fetchResult.observations().stream()
				.mapToLong(observation -> observation.body().length)
				.sum();
			if (candidate.sourceType != CrawlSourceType.SEED
					&& !inScope(fetchResult.finalTarget().asciiHost(), scopeHosts, plan.includeSubdomains())) {
				candidate.skip(CrawlUrlStatus.SKIPPED_SCOPE, "The redirect target is outside the crawl scope.");
				partialEvidence.add(new PartialFetchEvidence(
						fetchResult.observations(), fetchResult.tlsObservations()));
				continue;
			}

			UUID pageId = UUID.randomUUID();
			candidate.fetch(pageId);
			String finalKey = targetPolicy.normalizeForIdentity(
					fetchResult.finalTarget().normalizedUri().toString()).toString();
			Candidate duplicate = candidates.get(finalKey);
			if (duplicate != null && duplicate != candidate) {
				candidates.remove(finalKey, duplicate);
			}
			fetchedAliases.put(finalKey, candidate);
			pages.add(new CrawledPage(
					pageId,
					candidate.requestedUrl,
					candidate.normalizedKey,
					candidate.depth,
					candidate.sourceType,
					candidate.discoveredFromPageId,
					fetchResult));

			for (DiscoveredLink link : linkExtractor.extract(fetchResult.finalObservation())) {
				discover(
						link, pageId, candidate.depth + 1, plan, scopeHosts,
						candidates, fetchedAliases, frontier, queryVariants, pendingLinks);
			}
		}

		for (Candidate candidate : candidates.values()) {
			if (candidate.status == null) {
				candidate.skip(CrawlUrlStatus.SKIPPED_BUDGET, "The crawl budget was reached.");
			}
		}

		List<CrawlLink> links = pendingLinks.stream()
			.map(link -> link.result(candidateFor(
					link.normalizedTargetKey, candidates, fetchedAliases)))
			.toList();
		List<CrawlUrl> urls = candidates.values().stream().map(Candidate::result).toList();
		return new CrawlResult(seedFetch, pages, urls, links, partialEvidence);
	}

	private void discover(
			DiscoveredLink link,
			UUID sourcePageId,
			int depth,
			CrawlPlan plan,
			Set<String> scopeHosts,
			Map<String, Candidate> candidates,
			Map<String, Candidate> fetchedAliases,
			ArrayDeque<Candidate> frontier,
			Map<String, Integer> queryVariants,
			List<PendingLink> pendingLinks) {
		URI normalized;
		try {
			normalized = targetPolicy.normalizeForIdentity(link.targetUrl());
		}
		catch (TargetPolicyException exception) {
			pendingLinks.add(PendingLink.invalid(sourcePageId, link));
			return;
		}

		String normalizedKey = normalized.toString();
		if (!inScope(normalizedHost(normalized), scopeHosts, plan.includeSubdomains())) {
			pendingLinks.add(PendingLink.skipped(
					sourcePageId, link, normalizedKey, CrawlLinkStatus.SKIPPED_SCOPE));
			return;
		}

		Candidate candidate = candidateFor(normalizedKey, candidates, fetchedAliases);
		if (candidate == null && candidates.size() < MAX_DISCOVERED_URLS) {
			candidate = new Candidate(
					UUID.randomUUID(), normalizedKey, normalizedKey, depth,
					CrawlSourceType.LINK, sourcePageId);
			candidates.put(normalizedKey, candidate);
			if (!link.followable()) {
				candidate.skip(CrawlUrlStatus.SKIPPED_NOFOLLOW, "The link is marked nofollow.");
			}
			else if (depth > plan.maxDepth()) {
				candidate.skip(CrawlUrlStatus.SKIPPED_DEPTH, "The maximum crawl depth was reached.");
			}
			else if (!registerQueryVariant(normalized, queryVariants)) {
				candidate.skip(CrawlUrlStatus.SKIPPED_TRAP, "The per-path query variant limit was reached.");
			}
			else {
				frontier.addLast(candidate);
			}
		}

		if (candidate == null) {
			pendingLinks.add(PendingLink.skipped(
					sourcePageId, link, normalizedKey, CrawlLinkStatus.SKIPPED_BUDGET));
			return;
		}
		if (candidate.status == CrawlUrlStatus.SKIPPED_NOFOLLOW
				&& link.followable()
				&& depth <= plan.maxDepth()
				&& registerQueryVariant(normalized, queryVariants)) {
			candidate.reopen();
			frontier.addLast(candidate);
		}
		pendingLinks.add(PendingLink.pending(sourcePageId, link, normalizedKey));
	}

	private static Candidate candidateFor(
			String normalizedKey,
			Map<String, Candidate> candidates,
			Map<String, Candidate> fetchedAliases) {
		if (normalizedKey == null) {
			return null;
		}
		Candidate fetched = fetchedAliases.get(normalizedKey);
		return fetched != null ? fetched : candidates.get(normalizedKey);
	}

	private static boolean registerQueryVariant(URI uri, Map<String, Integer> variants) {
		if (uri.getRawQuery() == null) {
			return true;
		}
		String pathKey = uri.getScheme() + "://" + uri.getRawAuthority() + uri.getRawPath();
		int count = variants.merge(pathKey, 1, Integer::sum);
		return count <= MAX_QUERY_VARIANTS_PER_PATH;
	}

	private static boolean inScope(String host, Set<String> scopeHosts, boolean includeSubdomains) {
		String normalizedHost = host.toLowerCase(Locale.ROOT);
		return scopeHosts.stream().anyMatch(scopeHost -> normalizedHost.equals(scopeHost)
				|| includeSubdomains && normalizedHost.endsWith("." + scopeHost));
	}

	private static String normalizedHost(URI uri) {
		return uri.getHost().toLowerCase(Locale.ROOT);
	}

	private static String failureCode(RuntimeException exception) {
		if (exception instanceof SecureFetchException fetchException) {
			return fetchException.code().name();
		}
		if (exception instanceof TargetPolicyException policyException) {
			return policyException.code().name();
		}
		return "CRAWL_PAGE_FAILED";
	}

	private static CrawlLinkStatus linkStatus(CrawlUrlStatus status) {
		return switch (status) {
			case FETCHED -> CrawlLinkStatus.RESOLVED;
			case FAILED -> CrawlLinkStatus.FAILED;
			case SKIPPED_SCOPE -> CrawlLinkStatus.SKIPPED_SCOPE;
			case SKIPPED_DEPTH -> CrawlLinkStatus.SKIPPED_DEPTH;
			case SKIPPED_BUDGET -> CrawlLinkStatus.SKIPPED_BUDGET;
			case SKIPPED_NOFOLLOW -> CrawlLinkStatus.SKIPPED_NOFOLLOW;
			case SKIPPED_TRAP -> CrawlLinkStatus.SKIPPED_TRAP;
		};
	}

	private static final class Candidate {

		private final UUID id;
		private final String requestedUrl;
		private final String normalizedKey;
		private final int depth;
		private final CrawlSourceType sourceType;
		private final UUID discoveredFromPageId;
		private CrawlUrlStatus status;
		private UUID pageId;
		private String reason;

		private Candidate(
				UUID id, String requestedUrl, String normalizedKey, int depth,
				CrawlSourceType sourceType, UUID discoveredFromPageId) {
			this.id = id;
			this.requestedUrl = requestedUrl;
			this.normalizedKey = normalizedKey;
			this.depth = depth;
			this.sourceType = sourceType;
			this.discoveredFromPageId = discoveredFromPageId;
		}

		private void fetch(UUID pageId) {
			this.status = CrawlUrlStatus.FETCHED;
			this.pageId = pageId;
		}

		private void fail(String reason) {
			this.status = CrawlUrlStatus.FAILED;
			this.reason = reason;
		}

		private void skip(CrawlUrlStatus status, String reason) {
			if (this.status == null) {
				this.status = status;
				this.reason = reason;
			}
		}

		private void reopen() {
			this.status = null;
			this.reason = null;
		}

		private CrawlUrl result() {
			return new CrawlUrl(
					id, requestedUrl, normalizedKey, depth, sourceType,
					discoveredFromPageId, status, pageId, reason);
		}
	}

	private record PendingLink(
			UUID id,
			UUID sourcePageId,
			String targetUrl,
			String normalizedTargetKey,
			String rel,
			String anchorTextHash,
			int position,
			boolean followable,
			CrawlLinkStatus fixedStatus) {

		private static PendingLink pending(UUID sourcePageId, DiscoveredLink link, String normalizedTargetKey) {
			return new PendingLink(
					UUID.randomUUID(), sourcePageId, link.targetUrl(), normalizedTargetKey,
					link.rel(), link.anchorTextHash(), link.position(), link.followable(), null);
		}

		private static PendingLink skipped(
				UUID sourcePageId, DiscoveredLink link, String normalizedTargetKey,
				CrawlLinkStatus status) {
			return new PendingLink(
					UUID.randomUUID(), sourcePageId, link.targetUrl(), normalizedTargetKey,
					link.rel(), link.anchorTextHash(), link.position(), link.followable(), status);
		}

		private static PendingLink invalid(UUID sourcePageId, DiscoveredLink link) {
			return skipped(sourcePageId, link, null, CrawlLinkStatus.INVALID);
		}

		private CrawlLink result(Candidate candidate) {
			CrawlLinkStatus status = fixedStatus != null
					? fixedStatus
					: linkStatus(candidate.status);
			return new CrawlLink(
					id, sourcePageId, targetUrl, normalizedTargetKey,
					candidate == null ? null : candidate.pageId,
					rel, anchorTextHash, position, followable, status);
		}
	}
}
