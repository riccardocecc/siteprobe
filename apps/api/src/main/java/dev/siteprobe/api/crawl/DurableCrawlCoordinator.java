package dev.siteprobe.api.crawl;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.crawl.CrawlResult.CrawlSourceType;
import dev.siteprobe.api.crawl.CrawlResult.CrawlUrlStatus;
import dev.siteprobe.api.crawl.CrawlResult.CrawledPage;
import dev.siteprobe.api.crawl.CrawlResult.PartialFetchEvidence;
import dev.siteprobe.api.evidence.persistence.FetchEvidencePersistenceService;
import dev.siteprobe.api.httpfetch.FetchPurpose;
import dev.siteprobe.api.httpfetch.FetchTargetRejectedException;
import dev.siteprobe.api.httpfetch.SecureFetchException;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.httpfetch.SecureHttpFetcher;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.staticanalysis.StaticAnalysisService;
import dev.siteprobe.api.targetsecurity.TargetPolicyException;
import dev.siteprobe.api.targetsecurity.TargetUrlPolicy;

@Service
public class DurableCrawlCoordinator {

	private static final int STANDARD_MAX_REQUESTS = 500;
	private static final int FULL_MAX_REQUESTS = 2_000;
	private static final long STANDARD_MAX_BYTES = 150L * 1024 * 1024;
	private static final long FULL_MAX_BYTES = 500L * 1024 * 1024;
	private static final int DUPLICATE_EXPANSION_LIMIT = 5;

	private final SecureHttpFetcher fetcher;
	private final TargetUrlPolicy targetPolicy;
	private final StaticLinkExtractor linkExtractor;
	private final RobotsPolicyService robotsPolicyService;
	private final SitemapDiscoveryService sitemapDiscoveryService;
	private final FetchEvidencePersistenceService evidencePersistence;
	private final StaticAnalysisService staticAnalysis;
	private final DurableCrawlStore store;

	public DurableCrawlCoordinator(
			SecureHttpFetcher fetcher,
			TargetUrlPolicy targetPolicy,
			StaticLinkExtractor linkExtractor,
			RobotsPolicyService robotsPolicyService,
			SitemapDiscoveryService sitemapDiscoveryService,
			FetchEvidencePersistenceService evidencePersistence,
			StaticAnalysisService staticAnalysis,
			DurableCrawlStore store) {
		this.fetcher = fetcher;
		this.targetPolicy = targetPolicy;
		this.linkExtractor = linkExtractor;
		this.robotsPolicyService = robotsPolicyService;
		this.sitemapDiscoveryService = sitemapDiscoveryService;
		this.evidencePersistence = evidencePersistence;
		this.staticAnalysis = staticAnalysis;
		this.store = store;
	}

	@Transactional
	public void executeSeed(ScanId scanId, CrawlPlan plan) {
		SecureFetchResult seedFetch = fetcher.fetch(scanId, plan.requestedUrl());
		URI seedIdentity = targetPolicy.normalizeForIdentity(plan.requestedUrl());
		URI finalIdentity = targetPolicy.normalizeForIdentity(
				seedFetch.finalTarget().normalizedUri().toString());
		Set<String> scopeHosts = scopeHosts(seedIdentity, finalIdentity);

		RobotsPolicyService.Session robots = robotsPolicyService.open(scanId, plan.respectRobots());
		RobotsDecision seedRobots = robots.decide(finalIdentity);
		Set<String> knownKeys = new HashSet<>();
		knownKeys.add(seedIdentity.toString());
		knownKeys.add(finalIdentity.toString());
		SitemapDiscoveryService.Result sitemaps = plan.maxPages() > 1
				? sitemapDiscoveryService.discover(
						scanId,
						finalIdentity.resolve("/"),
						robots.sitemapUrls(),
						uri -> inScope(uri, scopeHosts, plan.includeSubdomains()),
						knownKeys,
						Math.max(0, 2_000 - knownKeys.size()),
						Math.max(0, maxRequests(plan) - seedFetch.observations().size() - robots.requestCount()),
						Math.max(0L, maxBytes(plan) - capturedBytes(seedFetch) - robots.capturedBytes()))
				: SitemapDiscoveryService.Result.empty();

		List<DiscoveredLink> links = linkExtractor.extract(seedFetch.finalObservation()).stream()
			.sorted(Comparator.comparingInt(DiscoveredLink::priority)
					.thenComparingInt(DiscoveredLink::position))
			.toList();
		List<PreparedSitemap> preparedSitemaps = sitemaps.discoveredUrls().stream()
			.map(item -> new PreparedSitemap(item, decision(robots, item.requestedUrl(),
					scopeHosts, plan.includeSubdomains())))
			.toList();
		List<PreparedLink> preparedLinks = links.stream()
			.map(link -> new PreparedLink(link, decision(robots, link.targetUrl(),
					scopeHosts, plan.includeSubdomains())))
			.toList();

		evidencePersistence.persist(seedFetch);
		persistEvidence(robots.evidence());
		persistEvidence(sitemaps.evidence());
		store.persistDiscoveryObservations(scanId, robots.observations(), sitemaps.observations());

		UUID pageId = UUID.randomUUID();
		staticAnalysis.analyzeAndPersist(new CrawledPage(
				pageId, plan.requestedUrl(), seedIdentity.toString(), 0,
				CrawlSourceType.SEED, null, seedFetch));
		store.initializeSeed(
				scanId, plan, seedFetch, pageId, seedRobots,
				maxRequests(plan), maxBytes(plan));
		store.account(
				scanId,
				robots.requestCount() + sitemaps.requestCount(),
				robots.capturedBytes() + sitemaps.capturedBytes());
		store.markIncomplete(scanId, robots.incomplete(), sitemaps.incomplete());
		store.recordOriginResult(
				scanId, finalIdentity, false, false,
				seedFetch.finalObservation().statusCode() >= 500);

		for (PreparedSitemap prepared : preparedSitemaps) {
			store.discoverSitemap(scanId, prepared.url(), prepared.robots());
		}
		for (PreparedLink prepared : preparedLinks) {
			store.discoverLink(scanId, pageId, prepared.link(), 1, prepared.robots());
		}
	}

	@Transactional
	public void executePage(ScanId scanId, UUID crawlUrlId) {
		DurableCrawlStore.WorkItem item = store.workItem(scanId, crawlUrlId);
		if (!item.status().equals("DISCOVERED") && !item.status().equals("FETCHING")) {
			return;
		}
		if (!store.networkBudgetAvailable(scanId)) {
			store.markSkipped(crawlUrlId, CrawlUrlStatus.SKIPPED_BUDGET,
					"The crawl request or byte budget was reached.", null);
			return;
		}

		store.markFetching(crawlUrlId);
		URI target = URI.create(item.normalizedKey());
		if (store.circuitOpen(scanId, target)) {
			store.markSkipped(crawlUrlId, CrawlUrlStatus.SKIPPED_TRAP,
					"The host circuit breaker is open after repeated timeout or server failures.", null);
			return;
		}
		DurableCrawlStore.State state = store.state(scanId);
		RobotsPolicyService.Session robots = robotsPolicyService.open(scanId, state.respectRobots());
		RobotsDecision pageDecision = robots.decide(target);
		if (!pageDecision.allowed()) {
			persistEvidence(robots.evidence());
			store.persistDiscoveryObservations(scanId, robots.observations(), List.of());
			store.account(scanId, robots.requestCount(), robots.capturedBytes());
			store.markIncomplete(scanId, robots.incomplete(), false);
			store.markSkipped(crawlUrlId, CrawlUrlStatus.SKIPPED_ROBOTS,
					"The URL is disallowed by robots.txt"
							+ (pageDecision.matchedDirective() == null
									? "." : " (" + pageDecision.matchedDirective() + ")."), null);
			return;
		}

		SecureFetchResult fetch;
		try {
			fetch = fetcher.fetch(scanId, item.requestedUrl(), FetchPurpose.PAGE, validated -> {
				if (!store.allowsTarget(scanId, validated.normalizedUri())) {
					throw new FetchTargetRejectedException(
							"CRAWL_SCOPE", validated.normalizedUri(),
							"The redirect target is outside the crawl scope.");
				}
				robots.check(validated);
			});
		}
		catch (RuntimeException failure) {
			persistEvidence(robots.evidence());
			store.persistDiscoveryObservations(scanId, robots.observations(), List.of());
			int partialRequests = 0;
			long partialBytes = 0;
			if (failure instanceof SecureFetchException secureFailure
					&& !secureFailure.partialObservations().isEmpty()) {
				evidencePersistence.persistPartial(
						secureFailure.partialObservations(), secureFailure.partialTlsObservations());
				partialRequests = secureFailure.partialObservations().size();
				partialBytes = secureFailure.partialObservations().stream()
					.mapToLong(observation -> observation.body().length).sum();
			}
			store.account(scanId, robots.requestCount() + partialRequests,
					robots.capturedBytes() + partialBytes);
			store.markIncomplete(scanId, robots.incomplete(), false);
			String code = failureCode(failure);
			if (failure instanceof SecureFetchException secureFailure
					&& secureFailure.getCause() instanceof FetchTargetRejectedException rejection
					&& rejection.reasonCode().equals("ROBOTS_DISALLOWED")) {
				store.markSkipped(
						crawlUrlId, CrawlUrlStatus.SKIPPED_ROBOTS,
						"A redirect target is disallowed by robots.txt.", null);
				return;
			}
			if (failure instanceof SecureFetchException secureFailure
					&& secureFailure.getCause() instanceof FetchTargetRejectedException rejection
					&& rejection.reasonCode().equals("CRAWL_SCOPE")) {
				store.markSkipped(
						crawlUrlId, CrawlUrlStatus.SKIPPED_SCOPE,
						"A redirect target is outside the crawl scope.", null);
				return;
			}
			throw failure;
		}

		List<DiscoveredLink> links = CrawlContentTypes.isHtml(fetch.finalObservation())
				? linkExtractor.extract(fetch.finalObservation()).stream()
					.sorted(Comparator.comparingInt(DiscoveredLink::priority)
							.thenComparingInt(DiscoveredLink::position))
					.toList()
				: List.of();
		List<PreparedLink> preparedLinks = links.stream()
			.map(link -> new PreparedLink(link, decision(robots, link.targetUrl(), scanId)))
			.toList();

		evidencePersistence.persist(fetch);
		persistEvidence(robots.evidence());
		store.persistDiscoveryObservations(scanId, robots.observations(), List.of());
		store.account(scanId, fetch.observations().size() + robots.requestCount(),
				capturedBytes(fetch) + robots.capturedBytes());
		store.markIncomplete(scanId, robots.incomplete(), false);
		store.recordOriginResult(
				scanId, target, false, false, fetch.finalObservation().statusCode() >= 500);

		if (!CrawlContentTypes.isHtml(fetch.finalObservation())) {
			store.markSkipped(
					crawlUrlId,
					CrawlUrlStatus.SKIPPED_CONTENT_TYPE,
					"The response is not an HTML document ("
							+ CrawlContentTypes.mediaType(fetch.finalObservation()).orElse("missing Content-Type")
							+ ").",
					fetch);
			return;
		}

		UUID pageId = UUID.randomUUID();
		staticAnalysis.analyzeAndPersist(new CrawledPage(
				pageId, item.requestedUrl(), item.normalizedKey(), item.depth(),
				item.sourceType(), item.discoveredFromPageId(), fetch));
		String canonical = links.stream()
			.filter(link -> link.kind() == DiscoveredLink.LinkKind.CANONICAL)
			.map(DiscoveredLink::targetUrl)
			.findFirst().orElse(null);
		store.markFetched(crawlUrlId, pageId, fetch, canonical);

		if (store.duplicateContentCount(scanId, fetch.finalObservation().bodySha256())
				> DUPLICATE_EXPANSION_LIMIT) {
			store.markDuplicateExpansionStopped(scanId);
			return;
		}
		for (PreparedLink prepared : preparedLinks) {
			store.discoverLink(scanId, pageId, prepared.link(), item.depth() + 1, prepared.robots());
		}
	}

	private RobotsDecision decision(
			RobotsPolicyService.Session robots,
			String rawUrl,
			Set<String> scopeHosts,
			boolean includeSubdomains) {
		try {
			URI normalized = targetPolicy.normalizeForIdentity(rawUrl);
			return inScope(normalized, scopeHosts, includeSubdomains)
					? robots.decide(normalized) : null;
		}
		catch (TargetPolicyException exception) {
			return null;
		}
	}

	private RobotsDecision decision(
			RobotsPolicyService.Session robots,
			String rawUrl,
			ScanId scanId) {
		try {
			URI normalized = targetPolicy.normalizeForIdentity(rawUrl);
			return store.allowsTarget(scanId, normalized) ? robots.decide(normalized) : null;
		}
		catch (TargetPolicyException exception) {
			return null;
		}
	}

	private void persistEvidence(List<PartialFetchEvidence> evidence) {
		for (PartialFetchEvidence partial : evidence) {
			if (!partial.httpObservations().isEmpty()) {
				evidencePersistence.persistPartial(
						partial.httpObservations(), partial.tlsObservations());
			}
		}
	}

	private static int maxRequests(CrawlPlan plan) {
		return plan.maxPages() > 25 ? FULL_MAX_REQUESTS : STANDARD_MAX_REQUESTS;
	}

	private static long maxBytes(CrawlPlan plan) {
		return plan.maxPages() > 25 ? FULL_MAX_BYTES : STANDARD_MAX_BYTES;
	}

	private static long capturedBytes(SecureFetchResult result) {
		return result.observations().stream().mapToLong(observation -> observation.body().length).sum();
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

	private static Set<String> scopeHosts(URI seed, URI finalUrl) {
		Set<String> hosts = new HashSet<>();
		hosts.add(seed.getHost().toLowerCase(Locale.ROOT));
		hosts.add(finalUrl.getHost().toLowerCase(Locale.ROOT));
		return hosts;
	}

	private static boolean inScope(URI uri, Set<String> scopeHosts, boolean includeSubdomains) {
		String host = uri.getHost().toLowerCase(Locale.ROOT);
		return scopeHosts.stream().anyMatch(scope -> host.equals(scope)
				|| includeSubdomains && host.endsWith("." + scope));
	}

	private record PreparedLink(DiscoveredLink link, RobotsDecision robots) {
	}

	private record PreparedSitemap(
			SitemapDiscoveryService.DiscoveredUrl url,
			RobotsDecision robots) {
	}
}
