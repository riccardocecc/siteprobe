package dev.siteprobe.api.crawl;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.siteprobe.api.crawl.CrawlResult.PartialFetchEvidence;
import dev.siteprobe.api.crawl.RobotsObservation.RobotsStatus;
import dev.siteprobe.api.httpfetch.FetchPurpose;
import dev.siteprobe.api.httpfetch.FetchTargetRejectedException;
import dev.siteprobe.api.httpfetch.SecureFetchException;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.httpfetch.SecureHttpFetcher;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.targetsecurity.TargetPolicyException;
import dev.siteprobe.api.targetsecurity.ValidatedTarget;

@Component
final class RobotsPolicyService {

	private final SecureHttpFetcher fetcher;
	private final RobotsTxtParser parser;
	private final JdbcTemplate jdbc;
	private final Map<PolicyKey, LoadedPolicy> sharedPolicies = new ConcurrentHashMap<>();

	RobotsPolicyService(SecureHttpFetcher fetcher, RobotsTxtParser parser, JdbcTemplate jdbc) {
		this.fetcher = fetcher;
		this.parser = parser;
		this.jdbc = jdbc;
	}

	Session open(ScanId scanId, boolean enabled) {
		return new Session(scanId, enabled);
	}

	final class Session {

		private final ScanId scanId;
		private final boolean enabled;
		private final Map<String, LoadedPolicy> policies = new LinkedHashMap<>();
		private final List<RobotsObservation> observations = new ArrayList<>();
		private final List<PartialFetchEvidence> evidence = new ArrayList<>();
		private boolean incomplete;

		private Session(ScanId scanId, boolean enabled) {
			this.scanId = scanId;
			this.enabled = enabled;
		}

		RobotsDecision decide(URI target) {
			if (!enabled) {
				return RobotsDecision.disabled();
			}
			URI origin = origin(target);
			LoadedPolicy policy = policies.computeIfAbsent(origin.toString(), ignored -> cachedOrLoad(origin));
			return policy.decide(target);
		}

		private LoadedPolicy cachedOrLoad(URI origin) {
			PolicyKey key = new PolicyKey(scanId.value(), origin.toString());
			LoadedPolicy cached = sharedPolicies.get(key);
			if (cached != null && persisted(cached.observation().observationId())) {
				return cached;
			}
			LoadedPolicy loaded = load(origin);
			if (sharedPolicies.size() > 1_000) {
				sharedPolicies.clear();
			}
			sharedPolicies.put(key, loaded);
			return loaded;
		}

		void check(ValidatedTarget target) {
			RobotsDecision decision = decide(target.normalizedUri());
			if (!decision.allowed()) {
				throw new FetchTargetRejectedException(
						"ROBOTS_DISALLOWED",
						target.normalizedUri(),
						"The target is disallowed by the applicable robots policy.");
			}
		}

		List<RobotsObservation> observations() {
			return List.copyOf(observations);
		}

		List<String> sitemapUrls() {
			return observations.stream()
				.flatMap(observation -> observation.sitemapUrls().stream())
				.distinct()
				.toList();
		}

		List<PartialFetchEvidence> evidence() {
			return List.copyOf(evidence);
		}

		boolean incomplete() {
			return incomplete;
		}

		int requestCount() {
			return evidence.stream().mapToInt(item -> item.httpObservations().size()).sum();
		}

		long capturedBytes() {
			return evidence.stream()
				.flatMap(item -> item.httpObservations().stream())
				.mapToLong(item -> item.body().length)
				.sum();
		}

		private LoadedPolicy load(URI origin) {
			URI robotsUrl = origin.resolve("/robots.txt");
			UUID observationId = UUID.randomUUID();
			try {
				SecureFetchResult result = fetcher.fetch(
						scanId, robotsUrl.toString(), FetchPurpose.ROBOTS);
				evidence.add(new PartialFetchEvidence(result.observations(), result.tlsObservations()));
				HttpExchangeObservation http = result.finalObservation();
				int statusCode = http.statusCode();
				if (statusCode >= 200 && statusCode < 300) {
					RobotsTxtParser.ParsedRobots parsed = parser.parse(http.body());
					boolean contentTypeValid = isRobotsContentType(http);
					if (http.bodyTruncated() || !parsed.valid() || !contentTypeValid) {
						incomplete = true;
						RobotsObservation observation = observation(
								observationId, origin, robotsUrl, result, RobotsStatus.INVALID,
								false, parsed.appliedUserAgent(), parsed.sitemapUrls(), errorCode(
									http.bodyTruncated(), parsed.valid(), contentTypeValid));
						observations.add(observation);
						return new LoadedPolicy(observation, parsed, false);
					}
					RobotsObservation observation = observation(
							observationId, origin, robotsUrl, result, RobotsStatus.AVAILABLE,
							true, parsed.appliedUserAgent(), parsed.sitemapUrls(), null);
					observations.add(observation);
					return new LoadedPolicy(observation, parsed, false);
				}
				if (statusCode >= 400 && statusCode < 500) {
					RobotsObservation observation = observation(
							observationId, origin, robotsUrl, result, RobotsStatus.UNAVAILABLE,
							true, null, List.of(), "HTTP_" + statusCode);
					observations.add(observation);
					return LoadedPolicy.allowAll(observation);
				}

				incomplete = true;
				RobotsObservation observation = observation(
						observationId, origin, robotsUrl, result, RobotsStatus.UNREACHABLE,
						false, null, List.of(), "HTTP_" + statusCode);
				observations.add(observation);
				return LoadedPolicy.denyAll(observation);
			}
			catch (SecureFetchException | TargetPolicyException exception) {
				incomplete = true;
				UUID httpObservationId = null;
				String finalUrl = robotsUrl.toString();
				Instant observedAt = Instant.now();
				if (exception instanceof SecureFetchException fetchFailure
						&& !fetchFailure.partialObservations().isEmpty()) {
					evidence.add(new PartialFetchEvidence(
							fetchFailure.partialObservations(), fetchFailure.partialTlsObservations()));
					HttpExchangeObservation last = fetchFailure.partialObservations().getLast();
					httpObservationId = last.observationId();
					finalUrl = last.url().toString();
					observedAt = last.observedAt();
				}
				RobotsObservation observation = new RobotsObservation(
						observationId, origin.toString(), robotsUrl.toString(), finalUrl,
						httpObservationId, RobotsStatus.UNREACHABLE, false, null, List.of(),
						failureCode(exception), observedAt);
				observations.add(observation);
				return LoadedPolicy.denyAll(observation);
			}
		}
	}

	private boolean persisted(UUID observationId) {
		Integer count = jdbc.queryForObject(
				"SELECT COUNT(*) FROM robots_observation WHERE id = ?",
				Integer.class,
				observationId);
		return count != null && count > 0;
	}

	private static RobotsObservation observation(
			UUID observationId,
			URI origin,
			URI robotsUrl,
			SecureFetchResult result,
			RobotsStatus status,
			boolean parseValid,
			String appliedUserAgent,
			List<String> sitemapUrls,
			String errorCode) {
		HttpExchangeObservation http = result.finalObservation();
		return new RobotsObservation(
				observationId,
				origin.toString(),
				robotsUrl.toString(),
				result.finalTarget().normalizedUri().toString(),
				http.observationId(),
				status,
				parseValid,
				appliedUserAgent,
				sitemapUrls,
				errorCode,
				http.observedAt());
	}

	private static boolean isRobotsContentType(HttpExchangeObservation observation) {
		return observation.headers().stream()
			.filter(header -> header.name().equalsIgnoreCase("Content-Type"))
			.map(header -> header.value().split(";", 2)[0].strip())
			.anyMatch(value -> value.equalsIgnoreCase("text/plain"));
	}

	private static String errorCode(
			boolean truncated,
			boolean encodingValid,
			boolean contentTypeValid) {
		if (truncated) {
			return "ROBOTS_BODY_TRUNCATED";
		}
		if (!encodingValid) {
			return "ROBOTS_ENCODING_INVALID";
		}
		return contentTypeValid ? null : "ROBOTS_CONTENT_TYPE_INVALID";
	}

	private static URI origin(URI target) {
		try {
			return new URI(
					target.getScheme(), null, target.getHost(), target.getPort(), "/", null, null);
		}
		catch (URISyntaxException exception) {
			throw new IllegalArgumentException("The robots origin could not be constructed.", exception);
		}
	}

	private static String failureCode(RuntimeException exception) {
		if (exception instanceof SecureFetchException fetchException) {
			return fetchException.code().name();
		}
		if (exception instanceof TargetPolicyException policyException) {
			return policyException.code().name();
		}
		return "ROBOTS_FETCH_FAILED";
	}

	private record LoadedPolicy(
			RobotsObservation observation,
			RobotsTxtParser.ParsedRobots parsed,
			boolean denyAll) {

		private static LoadedPolicy allowAll(RobotsObservation observation) {
			return new LoadedPolicy(observation, null, false);
		}

		private static LoadedPolicy denyAll(RobotsObservation observation) {
			return new LoadedPolicy(observation, null, true);
		}

		private RobotsDecision decide(URI target) {
			if (parsed != null) {
				return parsed.decide(observation.observationId(), target);
			}
			return new RobotsDecision(
					observation.observationId(),
					!denyAll,
					observation.appliedUserAgent(),
					denyAll ? "Robots policy unavailable" : null);
		}
	}

	private record PolicyKey(UUID scanId, String origin) {
	}
}
