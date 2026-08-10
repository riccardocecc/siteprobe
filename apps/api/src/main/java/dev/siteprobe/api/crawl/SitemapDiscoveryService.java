package dev.siteprobe.api.crawl;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.stereotype.Component;

import dev.siteprobe.api.crawl.CrawlResult.PartialFetchEvidence;
import dev.siteprobe.api.crawl.SitemapObservation.SitemapDiscoverySource;
import dev.siteprobe.api.crawl.SitemapObservation.SitemapDocumentKind;
import dev.siteprobe.api.crawl.SitemapObservation.SitemapEntryObservation;
import dev.siteprobe.api.crawl.SitemapObservation.SitemapEntryStatus;
import dev.siteprobe.api.crawl.SitemapObservation.SitemapEntryType;
import dev.siteprobe.api.crawl.SitemapObservation.SitemapStatus;
import dev.siteprobe.api.crawl.SitemapParser.ParsedEntry;
import dev.siteprobe.api.crawl.SitemapParser.ParsedSitemap;
import dev.siteprobe.api.crawl.SitemapParser.SitemapParseException;
import dev.siteprobe.api.httpfetch.FetchPurpose;
import dev.siteprobe.api.httpfetch.FetchTargetRejectedException;
import dev.siteprobe.api.httpfetch.SecureFetchErrorCode;
import dev.siteprobe.api.httpfetch.SecureFetchException;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.httpfetch.SecureHttpFetcher;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.targetsecurity.TargetPolicyException;
import dev.siteprobe.api.targetsecurity.TargetUrlPolicy;

@Component
final class SitemapDiscoveryService {

	static final int MAX_SITEMAP_FILES = 20;
	static final int MAX_NESTING_DEPTH = 2;

	private final SecureHttpFetcher fetcher;
	private final TargetUrlPolicy targetPolicy;
	private final SitemapParser parser;

	SitemapDiscoveryService(
			SecureHttpFetcher fetcher,
			TargetUrlPolicy targetPolicy,
			SitemapParser parser) {
		this.fetcher = fetcher;
		this.targetPolicy = targetPolicy;
		this.parser = parser;
	}

	Result discover(
			ScanId scanId,
			URI origin,
			List<String> declaredSitemaps,
			Predicate<URI> inScope,
			Set<String> knownPageKeys,
			int maxNewUrls,
			int requestBudget,
			long capturedByteBudget) {
		ArrayDeque<SitemapCandidate> frontier = new ArrayDeque<>();
		Set<String> sitemapKeys = new HashSet<>();
		Set<String> pageKeys = new HashSet<>(knownPageKeys);
		List<SitemapObservation> observations = new ArrayList<>();
		List<PartialFetchEvidence> evidence = new ArrayList<>();
		List<DiscoveredUrl> discoveredUrls = new ArrayList<>();
		MutableState state = new MutableState();

		int declaredProcessed = 0;
		for (String declared : declaredSitemaps) {
			if (declaredProcessed >= MAX_SITEMAP_FILES - 1) {
				state.incomplete = true;
				break;
			}
			scheduleRoot(
					declared, SitemapDiscoverySource.ROBOTS, true, inScope,
					sitemapKeys, frontier, observations, state);
			declaredProcessed++;
		}
		scheduleRoot(
				origin.resolve("/sitemap.xml").toString(), SitemapDiscoverySource.DEFAULT,
				false, inScope, sitemapKeys, frontier, observations, state);

		while (!frontier.isEmpty()) {
			SitemapCandidate candidate = frontier.removeFirst();
			if (state.requestCount >= requestBudget || state.capturedBytes >= capturedByteBudget) {
				observations.add(skipped(
						candidate, SitemapStatus.SKIPPED_BUDGET, "SITEMAP_CRAWL_BUDGET"));
				state.incomplete = true;
				continue;
			}
			load(
					scanId, candidate, inScope, pageKeys, sitemapKeys, frontier,
					observations, evidence, discoveredUrls, state,
					maxNewUrls, requestBudget, capturedByteBudget);
		}

		return new Result(
				observations, evidence, discoveredUrls, state.incomplete,
				state.requestCount, state.capturedBytes);
	}

	private void scheduleRoot(
			String rawUrl,
			SitemapDiscoverySource source,
			boolean required,
			Predicate<URI> inScope,
			Set<String> sitemapKeys,
			ArrayDeque<SitemapCandidate> frontier,
			List<SitemapObservation> observations,
			MutableState state) {
		UUID observationId = UUID.randomUUID();
		URI normalized;
		try {
			normalized = targetPolicy.normalizeForIdentity(rawUrl);
		}
		catch (TargetPolicyException exception) {
			observations.add(skipped(
					new SitemapCandidate(observationId, null, source, rawUrl, rawUrl, 0, required),
					SitemapStatus.INVALID, exception.code().name()));
			state.incomplete |= required;
			return;
		}
		SitemapCandidate candidate = new SitemapCandidate(
				observationId, null, source, rawUrl, normalized.toString(), 0, required);
		if (!inScope.test(normalized)) {
			observations.add(skipped(candidate, SitemapStatus.SKIPPED_SCOPE, "SITEMAP_OUTSIDE_SCOPE"));
			state.incomplete |= required;
			return;
		}
		if (!sitemapKeys.add(normalized.toString())) {
			return;
		}
		if (sitemapKeys.size() > MAX_SITEMAP_FILES) {
			observations.add(skipped(candidate, SitemapStatus.SKIPPED_BUDGET, "SITEMAP_FILE_LIMIT"));
			state.incomplete = true;
			return;
		}
		frontier.addLast(candidate);
	}

	private void load(
			ScanId scanId,
			SitemapCandidate candidate,
			Predicate<URI> inScope,
			Set<String> pageKeys,
			Set<String> sitemapKeys,
			ArrayDeque<SitemapCandidate> frontier,
			List<SitemapObservation> observations,
			List<PartialFetchEvidence> evidence,
			List<DiscoveredUrl> discoveredUrls,
			MutableState state,
			int maxNewUrls,
			int requestBudget,
			long capturedByteBudget) {
		try {
			SecureFetchResult result = fetcher.fetch(
					scanId,
					candidate.normalizedUrl,
					FetchPurpose.SITEMAP,
					target -> {
						if (!inScope.test(target.normalizedUri())) {
							throw new FetchTargetRejectedException(
									"SITEMAP_SCOPE",
									target.normalizedUri(),
									"The sitemap redirect target is outside the crawl scope.");
						}
					});
			evidence.add(new PartialFetchEvidence(result.observations(), result.tlsObservations()));
			state.add(result.observations());
			HttpExchangeObservation http = result.finalObservation();
			int statusCode = http.statusCode();
			if (statusCode >= 400 && statusCode < 500) {
				observations.add(observation(
						candidate, result, SitemapStatus.UNAVAILABLE, null, false,
						http.bodyTruncated(), "HTTP_" + statusCode, List.of()));
				state.incomplete |= candidate.required;
				return;
			}
			if (statusCode < 200 || statusCode >= 300) {
				observations.add(observation(
						candidate, result, SitemapStatus.UNREACHABLE, null, false,
						http.bodyTruncated(), "HTTP_" + statusCode, List.of()));
				state.incomplete = true;
				return;
			}
			if (http.bodyTruncated()) {
				observations.add(observation(
						candidate, result, SitemapStatus.INVALID, null, false,
						true, "SITEMAP_BODY_TRUNCATED", List.of()));
				state.incomplete = true;
				return;
			}

			ParsedSitemap parsed;
			try {
				parsed = parser.parse(http.body());
			}
			catch (SitemapParseException exception) {
				observations.add(observation(
						candidate, result, SitemapStatus.INVALID, null, false,
						false, exception.errorCode(), List.of()));
				state.incomplete = true;
				return;
			}

			boolean contentTypeValid = isSitemapContentType(http, parsed.compressed());
			List<SitemapEntryObservation> entries = processEntries(
					candidate, parsed, inScope, pageKeys, sitemapKeys, frontier,
					discoveredUrls, maxNewUrls);
			observations.add(observation(
					candidate,
					result,
					contentTypeValid ? SitemapStatus.AVAILABLE : SitemapStatus.INVALID,
					parsed.kind(),
					contentTypeValid,
					false,
					contentTypeValid ? null : "SITEMAP_CONTENT_TYPE_INVALID",
					entries));
			state.incomplete |= !contentTypeValid;

			if (state.requestCount >= requestBudget || state.capturedBytes >= capturedByteBudget) {
				state.incomplete |= !frontier.isEmpty();
			}
		}
		catch (SecureFetchException | TargetPolicyException exception) {
			state.incomplete = true;
			SitemapStatus status = isScopeRejection(exception)
					? SitemapStatus.SKIPPED_SCOPE
					: SitemapStatus.UNREACHABLE;
			UUID httpObservationId = null;
			String finalUrl = candidate.normalizedUrl;
			Instant observedAt = Instant.now();
			boolean bodyTruncated = false;
			if (exception instanceof SecureFetchException fetchFailure
					&& !fetchFailure.partialObservations().isEmpty()) {
				evidence.add(new PartialFetchEvidence(
						fetchFailure.partialObservations(), fetchFailure.partialTlsObservations()));
				state.add(fetchFailure.partialObservations());
				HttpExchangeObservation last = fetchFailure.partialObservations().getLast();
				httpObservationId = last.observationId();
				finalUrl = last.url().toString();
				observedAt = last.observedAt();
				bodyTruncated = last.bodyTruncated();
			}
			observations.add(new SitemapObservation(
					candidate.observationId, candidate.parentObservationId, candidate.source,
					candidate.requestedUrl, finalUrl, httpObservationId, status, null,
					candidate.nestingDepth, false, bodyTruncated, failureCode(exception),
					observedAt, List.of()));
		}
	}

	private List<SitemapEntryObservation> processEntries(
			SitemapCandidate parent,
			ParsedSitemap parsed,
			Predicate<URI> inScope,
			Set<String> pageKeys,
			Set<String> sitemapKeys,
			ArrayDeque<SitemapCandidate> frontier,
			List<DiscoveredUrl> discoveredUrls,
			int maxNewUrls) {
		List<SitemapEntryObservation> entries = new ArrayList<>();
		for (ParsedEntry entry : parsed.entries()) {
			URI normalized;
			try {
				normalized = targetPolicy.normalizeForIdentity(entry.location());
			}
			catch (TargetPolicyException exception) {
				entries.add(entry(
						entry, null, SitemapEntryStatus.SKIPPED_INVALID, exception.code().name()));
				continue;
			}
			String normalizedKey = normalized.toString();
			if (!inScope.test(normalized)) {
				entries.add(entry(
						entry, normalizedKey, SitemapEntryStatus.SKIPPED_SCOPE,
						"The sitemap entry is outside the crawl scope."));
				continue;
			}
			if (entry.type() == SitemapEntryType.URL) {
				if (!pageKeys.add(normalizedKey)) {
					entries.add(entry(entry, normalizedKey, SitemapEntryStatus.DUPLICATE, null));
				}
				else if (discoveredUrls.size() >= maxNewUrls) {
					entries.add(entry(
							entry, normalizedKey, SitemapEntryStatus.SKIPPED_BUDGET,
							"The sitemap URL discovery budget was reached."));
				}
				else {
					entries.add(entry(entry, normalizedKey, SitemapEntryStatus.ACCEPTED, null));
					discoveredUrls.add(new DiscoveredUrl(
							normalizedKey, normalizedKey, parent.observationId));
				}
				continue;
			}

			if (!sitemapKeys.add(normalizedKey)) {
				entries.add(entry(entry, normalizedKey, SitemapEntryStatus.DUPLICATE, null));
			}
			else if (parent.nestingDepth >= MAX_NESTING_DEPTH) {
				entries.add(entry(
						entry, normalizedKey, SitemapEntryStatus.SKIPPED_NESTING,
						"The sitemap nesting limit was reached."));
			}
			else if (sitemapKeys.size() > MAX_SITEMAP_FILES) {
				entries.add(entry(
						entry, normalizedKey, SitemapEntryStatus.SKIPPED_BUDGET,
						"The sitemap file limit was reached."));
			}
			else {
				entries.add(entry(entry, normalizedKey, SitemapEntryStatus.ACCEPTED, null));
				frontier.addLast(new SitemapCandidate(
						UUID.randomUUID(), parent.observationId, SitemapDiscoverySource.INDEX,
						entry.location(), normalizedKey, parent.nestingDepth + 1, true));
			}
		}
		return entries;
	}

	private static SitemapEntryObservation entry(
			ParsedEntry parsed,
			String normalizedKey,
			SitemapEntryStatus status,
			String reason) {
		return new SitemapEntryObservation(
				parsed.type(), parsed.location(), parsed.lastModified(), normalizedKey, status, reason);
	}

	private static SitemapObservation observation(
			SitemapCandidate candidate,
			SecureFetchResult result,
			SitemapStatus status,
			SitemapDocumentKind kind,
			boolean parseValid,
			boolean bodyTruncated,
			String errorCode,
			List<SitemapEntryObservation> entries) {
		HttpExchangeObservation http = result.finalObservation();
		return new SitemapObservation(
				candidate.observationId, candidate.parentObservationId, candidate.source,
				candidate.requestedUrl, result.finalTarget().normalizedUri().toString(),
				http.observationId(), status, kind, candidate.nestingDepth, parseValid,
				bodyTruncated, errorCode, http.observedAt(), entries);
	}

	private static SitemapObservation skipped(
			SitemapCandidate candidate,
			SitemapStatus status,
			String errorCode) {
		return new SitemapObservation(
				candidate.observationId, candidate.parentObservationId, candidate.source,
				candidate.requestedUrl, candidate.normalizedUrl, null, status, null,
				candidate.nestingDepth, false, false, errorCode, Instant.now(), List.of());
	}

	private static boolean isSitemapContentType(
			HttpExchangeObservation observation,
			boolean compressed) {
		Optional<String> mediaType = CrawlContentTypes.mediaType(observation);
		if (mediaType.isEmpty()) {
			return false;
		}
		String value = mediaType.orElseThrow().toLowerCase(Locale.ROOT);
		if (value.equals("application/xml") || value.equals("text/xml") || value.endsWith("+xml")) {
			return true;
		}
		return compressed && (value.equals("application/gzip")
				|| value.equals("application/x-gzip") || value.equals("application/octet-stream"));
	}

	private static boolean isScopeRejection(RuntimeException exception) {
		return exception instanceof SecureFetchException fetchException
				&& fetchException.code() == SecureFetchErrorCode.CRAWL_POLICY_REJECTED
				&& fetchException.getCause() instanceof FetchTargetRejectedException rejection
				&& rejection.reasonCode().equals("SITEMAP_SCOPE");
	}

	private static String failureCode(RuntimeException exception) {
		if (exception instanceof SecureFetchException fetchException) {
			return fetchException.code().name();
		}
		if (exception instanceof TargetPolicyException policyException) {
			return policyException.code().name();
		}
		return "SITEMAP_FETCH_FAILED";
	}

	record Result(
			List<SitemapObservation> observations,
			List<PartialFetchEvidence> evidence,
			List<DiscoveredUrl> discoveredUrls,
			boolean incomplete,
			int requestCount,
			long capturedBytes) {

		Result {
			observations = List.copyOf(observations);
			evidence = List.copyOf(evidence);
			discoveredUrls = List.copyOf(discoveredUrls);
		}

		static Result empty() {
			return new Result(List.of(), List.of(), List.of(), false, 0, 0);
		}
	}

	record DiscoveredUrl(String requestedUrl, String normalizedKey, UUID observationId) {
	}

	private record SitemapCandidate(
			UUID observationId,
			UUID parentObservationId,
			SitemapDiscoverySource source,
			String requestedUrl,
			String normalizedUrl,
			int nestingDepth,
			boolean required) {
	}

	private static final class MutableState {
		private int requestCount;
		private long capturedBytes;
		private boolean incomplete;

		private void add(List<HttpExchangeObservation> httpObservations) {
			requestCount += httpObservations.size();
			capturedBytes += httpObservations.stream()
				.mapToLong(observation -> observation.body().length)
				.sum();
		}
	}
}
