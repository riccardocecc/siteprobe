package dev.siteprobe.api.crawl;

import java.net.URI;
import java.net.URISyntaxException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.crawl.CrawlResult.CrawlSourceType;
import dev.siteprobe.api.crawl.CrawlResult.CrawlUrlStatus;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.scan.orchestration.ScanTaskPlanner;
import dev.siteprobe.api.targetsecurity.TargetPolicyException;
import dev.siteprobe.api.targetsecurity.TargetUrlPolicy;

@Service
public class DurableCrawlStore {

	private static final int PATH_TEMPLATE_LIMIT = 50;
	private static final int CALENDAR_LIMIT = 20;
	private static final int PAGINATION_LIMIT = 20;
	private static final Pattern CALENDAR = Pattern.compile(
			"(?:^|/)(?:19|20)\\d{2}(?:/|-)(?:0?[1-9]|1[0-2])(?:/|-)(?:0?[1-9]|[12]\\d|3[01])(?:/|$)");
	private static final Pattern PAGINATION = Pattern.compile(
			"(?:^|/)(?:page|pagina|p)/?\\d+(?:/|$)|(?:^|&)(?:page|pagina|p)=\\d+(?:&|$)",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern TEMPLATE_SEGMENT = Pattern.compile(
			"(?<=/)(?:\\d{2,}|[0-9a-f]{8}-[0-9a-f-]{27,})(?=/|$)",
			Pattern.CASE_INSENSITIVE);

	private final JdbcTemplate jdbc;
	private final TargetUrlPolicy targetPolicy;
	private final ScanTaskPlanner taskPlanner;

	public DurableCrawlStore(
			JdbcTemplate jdbc,
			TargetUrlPolicy targetPolicy,
			ScanTaskPlanner taskPlanner) {
		this.jdbc = jdbc;
		this.targetPolicy = targetPolicy;
		this.taskPlanner = taskPlanner;
	}

	@Transactional
	public UUID initializeSeed(
			ScanId scanId,
			CrawlPlan plan,
			SecureFetchResult fetch,
			UUID pageId,
			RobotsDecision robots,
			int maxRequests,
			long maxTransferredBytes) {
		URI seedIdentity = targetPolicy.normalizeForIdentity(plan.requestedUrl());
		URI finalIdentity = targetPolicy.normalizeForIdentity(
				fetch.finalTarget().normalizedUri().toString());
		UUID crawlUrlId = UUID.randomUUID();
		Instant now = Instant.now();
		jdbc.update("""
				INSERT INTO crawl_url (
				  id, scan_id, requested_url, normalized_key, depth, source_type,
				  discovered_from_page_id, status, page_id, reason,
				  robots_observation_id, robots_allowed, robots_user_agent, robots_rule,
				  sitemap_observation_id, final_url, final_status_code, content_type,
				  content_sha256, redirect_count, path_template, query_key_set,
				  priority, fetched_at, created_at, updated_at
				) VALUES (?, ?, ?, ?, 0, 'SEED', NULL, 'FETCHED', ?, ?, ?, ?, ?, ?, NULL,
				          ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?)
				""", crawlUrlId, scanId.value(), plan.requestedUrl(), finalIdentity.toString(),
				pageId, robots != null && !robots.allowed()
						? "The seed was analyzed despite the applicable robots rule"
								+ (robots.matchedDirective() == null
										? "." : ": " + robots.matchedDirective()) : null,
				robots == null ? null : robots.observationId(),
				robots == null ? null : robots.allowed(),
				robots == null ? null : robots.matchedUserAgent(),
				robots == null ? null : robots.matchedDirective(),
				finalIdentity.toString(), fetch.finalObservation().statusCode(),
				CrawlContentTypes.mediaType(fetch.finalObservation()).orElse(null),
				fetch.finalObservation().bodySha256(), fetch.observations().size() - 1,
				pathTemplate(finalIdentity), queryKeySet(finalIdentity),
				Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));

		jdbc.update("""
				INSERT INTO crawl_scan_state (
				  scan_id, seed_crawl_url_id, seed_origin, final_origin,
				  max_pages, max_depth, max_requests, max_transferred_bytes,
				  max_discovered_urls, max_query_variants_per_path,
				  include_subdomains, respect_robots, requests_used, transferred_bytes,
				  created_at, updated_at
				) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 2000, 3, ?, ?, ?, ?, ?, ?)
				""", scanId.value(), crawlUrlId, origin(seedIdentity).toString(),
				origin(finalIdentity).toString(), plan.maxPages(), plan.maxDepth(),
				maxRequests, maxTransferredBytes, plan.includeSubdomains(), plan.respectRobots(),
				fetch.observations().size(), capturedBytes(fetch),
				Timestamp.from(now), Timestamp.from(now));
		return crawlUrlId;
	}

	@Transactional
	public void persistDiscoveryObservations(
			ScanId scanId,
			List<RobotsObservation> robotsObservations,
			List<SitemapObservation> sitemapObservations) {
		Instant now = Instant.now();
		for (RobotsObservation observation : robotsObservations) {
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
		for (SitemapObservation observation : sitemapObservations) {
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
	}

	@Transactional
	public Discovery discoverSitemap(
			ScanId scanId,
			SitemapDiscoveryService.DiscoveredUrl discovered,
			RobotsDecision robots) {
		return discover(scanId, null, discovered.requestedUrl(), 0, CrawlSourceType.SITEMAP,
				discovered.observationId(), null, robots, 10);
	}

	@Transactional
	public Discovery discoverLink(
			ScanId scanId,
			UUID sourcePageId,
			DiscoveredLink link,
			int depth,
			RobotsDecision robots) {
		return discover(scanId, sourcePageId, link.targetUrl(), depth, CrawlSourceType.LINK,
				null, link, robots, link.priority());
	}

	private Discovery discover(
			ScanId scanId,
			UUID sourcePageId,
			String requestedUrl,
			int depth,
			CrawlSourceType sourceType,
			UUID sitemapObservationId,
			DiscoveredLink link,
			RobotsDecision robots,
			int priority) {
		State state = state(scanId);
		URI normalized;
		try {
			normalized = targetPolicy.normalizeForIdentity(requestedUrl);
		}
		catch (TargetPolicyException exception) {
			if (link != null) {
				insertEdge(scanId, sourcePageId, link, null, null, "INVALID", true);
			}
			return new Discovery(null, "INVALID", false);
		}
		String key = normalized.toString();
		Existing existing = existing(scanId, key);
		if (existing != null) {
			if (link != null) {
				insertEdge(scanId, sourcePageId, link, key, existing, edgeStatus(existing), false);
			}
			return new Discovery(existing.id(), existing.status(), false);
		}

		boolean external = !inScope(normalized, state);
		if (external) {
			if (link != null) {
				insertEdge(scanId, sourcePageId, link, key, null, "SKIPPED_SCOPE", true);
			}
			return new Discovery(null, "SKIPPED_SCOPE", false);
		}

		String status = "DISCOVERED";
		String reason = null;
		if (link != null && !link.followable() && link.kind() == DiscoveredLink.LinkKind.ANCHOR) {
			status = "SKIPPED_NOFOLLOW";
			reason = "The link is marked nofollow.";
		}
		else if (depth > state.maxDepth()) {
			status = "SKIPPED_DEPTH";
			reason = "The maximum crawl depth was reached.";
		}
		else if (robots != null && !robots.allowed()) {
			status = "SKIPPED_ROBOTS";
			reason = robots.matchedDirective() == null
					? "The URL is disallowed by robots.txt."
					: "The URL is disallowed by robots.txt (" + robots.matchedDirective() + ").";
		}
		else if (isCircuitOpen(scanId, origin(normalized).toString())) {
			status = "SKIPPED_TRAP";
			reason = "The host circuit breaker is open after repeated timeout or server failures.";
		}
		else {
			String trap = trapReason(scanId, normalized, state.maxQueryVariantsPerPath());
			if (trap != null) {
				status = "SKIPPED_TRAP";
				reason = trap;
			}
		}
		int discoveredCount = count(scanId, "SELECT COUNT(*) FROM crawl_url WHERE scan_id = ?");
		int scheduledCount = count(scanId, """
				SELECT COUNT(*) FROM crawl_url
				WHERE scan_id = ? AND status IN ('DISCOVERED', 'FETCHING', 'FETCHED')
				""");
		if (status.equals("DISCOVERED")
				&& (discoveredCount >= state.maxDiscoveredUrls() || scheduledCount >= state.maxPages())) {
			status = "SKIPPED_BUDGET";
			reason = "The crawl page or discovery budget was reached.";
		}

		UUID crawlUrlId = UUID.randomUUID();
		Instant now = Instant.now();
		jdbc.update("""
				INSERT INTO crawl_url (
				  id, scan_id, requested_url, normalized_key, depth, source_type,
				  discovered_from_page_id, status, reason, robots_observation_id,
				  robots_allowed, robots_user_agent, robots_rule, sitemap_observation_id,
				  path_template, query_key_set, priority, created_at, updated_at
				) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", crawlUrlId, scanId.value(), requestedUrl, key, depth, sourceType.name(),
				sourcePageId, status, reason, robots == null ? null : robots.observationId(),
				robots == null ? null : robots.allowed(),
				robots == null ? null : robots.matchedUserAgent(),
				robots == null ? null : robots.matchedDirective(), sitemapObservationId,
				pathTemplate(normalized), queryKeySet(normalized), priority,
				Timestamp.from(now), Timestamp.from(now));
		Existing created = new Existing(crawlUrlId, status, null, null, null, false);
		if (link != null) {
			insertEdge(scanId, sourcePageId, link, key, created, edgeStatus(created), false);
		}
		boolean enqueued = status.equals("DISCOVERED");
		if (enqueued) {
			UUID taskId = taskPlanner.enqueuePage(scanId, crawlUrlId);
			jdbc.update("UPDATE crawl_url SET task_id = ?, updated_at = ? WHERE id = ?",
					taskId, Timestamp.from(Instant.now()), crawlUrlId);
		}
		return new Discovery(crawlUrlId, status, enqueued);
	}

	@Transactional(readOnly = true)
	public WorkItem workItem(ScanId scanId, UUID crawlUrlId) {
		return jdbc.queryForObject("""
				SELECT id, requested_url, normalized_key, depth, source_type,
				       discovered_from_page_id, status, priority
				FROM crawl_url WHERE scan_id = ? AND id = ?
				""", (rs, row) -> new WorkItem(
				rs.getObject("id", UUID.class), rs.getString("requested_url"),
				rs.getString("normalized_key"), rs.getInt("depth"),
				CrawlSourceType.valueOf(rs.getString("source_type")),
				rs.getObject("discovered_from_page_id", UUID.class),
				rs.getString("status"), rs.getInt("priority")),
				scanId.value(), crawlUrlId);
	}

	@Transactional
	public void markFetching(UUID crawlUrlId) {
		jdbc.update("""
				UPDATE crawl_url SET status = 'FETCHING', updated_at = ?
				WHERE id = ? AND status = 'DISCOVERED'
				""", Timestamp.from(Instant.now()), crawlUrlId);
	}

	@Transactional
	public void markFetched(UUID crawlUrlId, UUID pageId, SecureFetchResult fetch, String canonicalUrl) {
		Instant now = Instant.now();
		jdbc.update("""
				UPDATE crawl_url
				SET status = 'FETCHED', page_id = ?, final_url = ?, final_status_code = ?,
				    content_type = ?, content_sha256 = ?, canonical_url = ?, redirect_count = ?,
				    fetched_at = ?, updated_at = ?
				WHERE id = ?
				""", pageId, fetch.finalTarget().normalizedUri().toString(),
				fetch.finalObservation().statusCode(),
				CrawlContentTypes.mediaType(fetch.finalObservation()).orElse(null),
				fetch.finalObservation().bodySha256(), canonicalUrl,
				fetch.observations().size() - 1, Timestamp.from(now), Timestamp.from(now), crawlUrlId);
		resolveLinks(crawlUrlId);
	}

	@Transactional
	public void markSkipped(UUID crawlUrlId, CrawlUrlStatus status, String reason, SecureFetchResult fetch) {
		Instant now = Instant.now();
		jdbc.update("""
				UPDATE crawl_url
				SET status = ?, reason = ?, final_url = COALESCE(?, final_url),
				    final_status_code = COALESCE(?, final_status_code),
				    content_type = COALESCE(?, content_type),
				    content_sha256 = COALESCE(?, content_sha256),
				    redirect_count = COALESCE(?, redirect_count), fetched_at = ?, updated_at = ?
				WHERE id = ?
				""", status.name(), reason,
				fetch == null ? null : fetch.finalTarget().normalizedUri().toString(),
				fetch == null ? null : fetch.finalObservation().statusCode(),
				fetch == null ? null : CrawlContentTypes.mediaType(fetch.finalObservation()).orElse(null),
				fetch == null ? null : fetch.finalObservation().bodySha256(),
				fetch == null ? null : fetch.observations().size() - 1,
				Timestamp.from(now), Timestamp.from(now), crawlUrlId);
		resolveLinks(crawlUrlId);
	}

	@Transactional
	public void markFailed(UUID crawlUrlId, String reason) {
		jdbc.update("UPDATE crawl_url SET status = 'FAILED', reason = ?, updated_at = ? WHERE id = ?",
				reason, Timestamp.from(Instant.now()), crawlUrlId);
		resolveLinks(crawlUrlId);
	}

	@Transactional
	public void account(ScanId scanId, int requests, long bytes) {
		jdbc.update("""
				UPDATE crawl_scan_state
				SET requests_used = requests_used + ?, transferred_bytes = transferred_bytes + ?,
				    updated_at = ? WHERE scan_id = ?
				""", requests, bytes, Timestamp.from(Instant.now()), scanId.value());
	}

	@Transactional(readOnly = true)
	public boolean networkBudgetAvailable(ScanId scanId) {
		State state = state(scanId);
		return state.requestsUsed() < state.maxRequests()
				&& state.transferredBytes() < state.maxTransferredBytes();
	}

	@Transactional(readOnly = true)
	public boolean allowsTarget(ScanId scanId, URI target) {
		return inScope(target, state(scanId));
	}

	@Transactional(readOnly = true)
	public boolean circuitOpen(ScanId scanId, URI target) {
		return isCircuitOpen(scanId, origin(target).toString());
	}

	@Transactional
	public void markIncomplete(ScanId scanId, boolean robots, boolean sitemap) {
		jdbc.update("""
				UPDATE crawl_scan_state
				SET robots_incomplete = robots_incomplete OR ?,
				    sitemap_incomplete = sitemap_incomplete OR ?, updated_at = ?
				WHERE scan_id = ?
				""", robots, sitemap, Timestamp.from(Instant.now()), scanId.value());
	}

	@Transactional
	public void recordOriginResult(ScanId scanId, URI target, boolean failed, boolean timeout, boolean serverError) {
		String value = origin(target).toString();
		Instant now = Instant.now();
		jdbc.update("""
				INSERT INTO crawl_origin_health (
				  scan_id, origin, request_count, failure_count, timeout_count,
				  server_error_count, circuit_open, updated_at
				) VALUES (?, ?, 1, ?, ?, ?, FALSE, ?)
				ON CONFLICT (scan_id, origin) DO UPDATE SET
				  request_count = crawl_origin_health.request_count + 1,
				  failure_count = crawl_origin_health.failure_count + EXCLUDED.failure_count,
				  timeout_count = crawl_origin_health.timeout_count + EXCLUDED.timeout_count,
				  server_error_count = crawl_origin_health.server_error_count + EXCLUDED.server_error_count,
				  circuit_open = (crawl_origin_health.request_count + 1 >= 5
				    AND (crawl_origin_health.failure_count + EXCLUDED.failure_count
				      + crawl_origin_health.server_error_count + EXCLUDED.server_error_count) * 100
				      >= (crawl_origin_health.request_count + 1) * 60),
				  updated_at = EXCLUDED.updated_at
				""", scanId.value(), value, failed ? 1 : 0, timeout ? 1 : 0,
				serverError ? 1 : 0, Timestamp.from(now));
	}

	@Transactional(readOnly = true)
	public int duplicateContentCount(ScanId scanId, String sha256) {
		return count(scanId, "SELECT COUNT(*) FROM crawl_url WHERE scan_id = ? AND content_sha256 = '"
				+ safeHash(sha256) + "'");
	}

	@Transactional
	public void markDuplicateExpansionStopped(ScanId scanId) {
		jdbc.update("""
				UPDATE crawl_scan_state SET duplicate_expansion_stopped = TRUE, updated_at = ?
				WHERE scan_id = ?
				""", Timestamp.from(Instant.now()), scanId.value());
	}

	@Transactional(readOnly = true)
	public State state(ScanId scanId) {
		return jdbc.queryForObject("""
				SELECT seed_origin, final_origin, max_pages, max_depth, max_requests,
				       max_transferred_bytes, max_discovered_urls,
				       max_query_variants_per_path, include_subdomains, respect_robots,
				       requests_used, transferred_bytes, robots_incomplete,
				       sitemap_incomplete, duplicate_expansion_stopped
				FROM crawl_scan_state WHERE scan_id = ?
				""", (rs, row) -> new State(
				rs.getString("seed_origin"), rs.getString("final_origin"),
				rs.getInt("max_pages"), rs.getInt("max_depth"), rs.getInt("max_requests"),
				rs.getLong("max_transferred_bytes"), rs.getInt("max_discovered_urls"),
				rs.getInt("max_query_variants_per_path"), rs.getBoolean("include_subdomains"),
				rs.getBoolean("respect_robots"), rs.getInt("requests_used"),
				rs.getLong("transferred_bytes"), rs.getBoolean("robots_incomplete"),
				rs.getBoolean("sitemap_incomplete"), rs.getBoolean("duplicate_expansion_stopped")),
				scanId.value());
	}

	private String trapReason(ScanId scanId, URI uri, int queryLimit) {
		String path = uri.getRawPath() == null ? "/" : uri.getRawPath();
		String query = uri.getRawQuery();
		if (query != null) {
			if (!consume(scanId, "QUERY_PATH", origin(uri) + path, queryLimit)) {
				return "Query explosion detected: the per-path variant budget was reached.";
			}
			if (!consume(scanId, "QUERY_KEY_SET", origin(uri) + path + "?" + queryKeySet(uri), queryLimit)) {
				return "Query parameter growth detected for the same key set.";
			}
		}
		if (!consume(scanId, "PATH_TEMPLATE", origin(uri) + pathTemplate(uri), PATH_TEMPLATE_LIMIT)) {
			return "Path-template expansion detected.";
		}
		String combined = path + (query == null ? "" : "?" + query);
		if (CALENDAR.matcher(combined).find()
				&& !consume(scanId, "CALENDAR", origin(uri) + calendarKey(combined), CALENDAR_LIMIT)) {
			return "Calendar URL pattern exceeded its crawl budget.";
		}
		if (PAGINATION.matcher(combined).find()
				&& !consume(scanId, "PAGINATION", origin(uri) + paginationKey(combined), PAGINATION_LIMIT)) {
			return "Pagination sequence exceeded its crawl budget.";
		}
		return null;
	}

	private boolean consume(ScanId scanId, String type, String key, int limit) {
		Integer accepted = jdbc.queryForObject("""
				INSERT INTO crawl_pattern_budget (
				  scan_id, pattern_type, pattern_key, accepted_count, limit_value, updated_at
				) VALUES (?, ?, ?, 1, ?, ?)
				ON CONFLICT (scan_id, pattern_type, pattern_key) DO UPDATE SET
				  accepted_count = crawl_pattern_budget.accepted_count + 1,
				  updated_at = EXCLUDED.updated_at
				RETURNING accepted_count
				""", Integer.class, scanId.value(), type, key, limit, Timestamp.from(Instant.now()));
		return accepted != null && accepted <= limit;
	}

	private boolean isCircuitOpen(ScanId scanId, String origin) {
		Boolean open = jdbc.query("""
				SELECT circuit_open FROM crawl_origin_health WHERE scan_id = ? AND origin = ?
				""", rs -> rs.next() ? rs.getBoolean(1) : false, scanId.value(), origin);
		return Boolean.TRUE.equals(open);
	}

	private Existing existing(ScanId scanId, String normalizedKey) {
		List<Existing> values = jdbc.query("""
				SELECT id, status, page_id, final_status_code, final_url, redirect_count > 0 AS redirected
				FROM crawl_url WHERE scan_id = ? AND normalized_key = ?
				""", (rs, row) -> new Existing(
				rs.getObject("id", UUID.class), rs.getString("status"),
				rs.getObject("page_id", UUID.class), (Integer) rs.getObject("final_status_code"),
				rs.getString("final_url"), rs.getBoolean("redirected")),
				scanId.value(), normalizedKey);
		return values.isEmpty() ? null : values.getFirst();
	}

	private void insertEdge(
			ScanId scanId,
			UUID sourcePageId,
			DiscoveredLink link,
			String normalizedKey,
			Existing target,
			String status,
			boolean external) {
		jdbc.update("""
				INSERT INTO link_edge (
				  id, scan_id, source_page_id, target_url, normalized_target_key,
				  resolved_page_id, rel, anchor_text_hash, position, followable, status,
				  link_kind, target_fragment_hash, primary_navigation, external,
				  target_status_code, target_redirected, created_at
				) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", UUID.randomUUID(), scanId.value(), sourcePageId, link.targetUrl(), normalizedKey,
				target == null ? null : target.pageId(), link.rel(), link.anchorTextHash(),
				link.position(), link.followable(), status, link.kind().name(),
				link.targetFragmentHash(), link.primaryNavigation(), external,
				target == null ? null : target.statusCode(), target != null && target.redirected(),
				Timestamp.from(Instant.now()));
	}

	private void resolveLinks(UUID crawlUrlId) {
		Existing target = jdbc.queryForObject("""
				SELECT id, status, page_id, final_status_code, final_url, redirect_count > 0 AS redirected
				FROM crawl_url WHERE id = ?
				""", (rs, row) -> new Existing(
				rs.getObject("id", UUID.class), rs.getString("status"),
				rs.getObject("page_id", UUID.class), (Integer) rs.getObject("final_status_code"),
				rs.getString("final_url"), rs.getBoolean("redirected")), crawlUrlId);
		if (target == null) {
			return;
		}
		String status = edgeStatus(target);
		jdbc.update("""
				UPDATE link_edge
				SET resolved_page_id = ?, status = ?, target_status_code = ?, target_redirected = ?
				WHERE scan_id = (SELECT scan_id FROM crawl_url WHERE id = ?)
				  AND normalized_target_key = ? AND status = 'PENDING'
				""", target.pageId(), status, target.statusCode(), target.redirected(),
				crawlUrlId, jdbc.queryForObject("SELECT normalized_key FROM crawl_url WHERE id = ?", String.class, crawlUrlId));
	}

	private static String edgeStatus(String crawlStatus) {
		return switch (crawlStatus) {
			case "DISCOVERED", "FETCHING" -> "PENDING";
			case "FETCHED" -> "RESOLVED";
			case "FAILED" -> "FAILED";
			default -> crawlStatus;
		};
	}

	private static String edgeStatus(Existing target) {
		if (target.status().equals("FETCHED") && target.statusCode() != null && target.statusCode() >= 400) {
			return "BROKEN";
		}
		if (target.status().equals("FETCHED") && target.redirected()) {
			return "REDIRECT";
		}
		return edgeStatus(target.status());
	}

	private boolean inScope(URI target, State state) {
		String targetHost = target.getHost().toLowerCase(Locale.ROOT);
		Set<String> hosts = new HashSet<>();
		hosts.add(URI.create(state.seedOrigin()).getHost().toLowerCase(Locale.ROOT));
		hosts.add(URI.create(state.finalOrigin()).getHost().toLowerCase(Locale.ROOT));
		return hosts.stream().anyMatch(host -> targetHost.equals(host)
				|| state.includeSubdomains() && targetHost.endsWith("." + host));
	}

	private int count(ScanId scanId, String sql) {
		Integer value = jdbc.queryForObject(sql, Integer.class, scanId.value());
		return value == null ? 0 : value;
	}

	private static long capturedBytes(SecureFetchResult fetch) {
		return fetch.observations().stream().mapToLong(item -> item.body().length).sum();
	}

	private static URI origin(URI value) {
		try {
			return new URI(value.getScheme(), null, value.getHost(), value.getPort(), "/", null, null);
		}
		catch (URISyntaxException exception) {
			throw new IllegalArgumentException("The crawl origin could not be constructed.", exception);
		}
	}

	private static String pathTemplate(URI uri) {
		String path = uri.getRawPath() == null || uri.getRawPath().isBlank() ? "/" : uri.getRawPath();
		return TEMPLATE_SEGMENT.matcher(path).replaceAll("{n}");
	}

	private static String queryKeySet(URI uri) {
		if (uri.getRawQuery() == null || uri.getRawQuery().isBlank()) {
			return "";
		}
		Set<String> keys = new TreeSet<>();
		for (String item : uri.getRawQuery().split("&")) {
			int separator = item.indexOf('=');
			keys.add((separator < 0 ? item : item.substring(0, separator)).toLowerCase(Locale.ROOT));
		}
		return String.join("&", keys);
	}

	private static String calendarKey(String value) {
		return value.replaceAll("(?:19|20)\\d{2}", "{year}")
			.replaceAll("(?<=[/-])\\d{1,2}(?=[/-]|$)", "{part}");
	}

	private static String paginationKey(String value) {
		return value.replaceAll("(?i)(page|pagina|p)(?:/|=)?\\d+", "$1{n}");
	}

	private static String safeHash(String value) {
		if (value == null || !value.matches("[0-9a-f]{64}")) {
			throw new IllegalArgumentException("A SHA-256 value is required.");
		}
		return value;
	}

	public record Discovery(UUID crawlUrlId, String status, boolean enqueued) {
	}

	public record WorkItem(
			UUID id,
			String requestedUrl,
			String normalizedKey,
			int depth,
			CrawlSourceType sourceType,
			UUID discoveredFromPageId,
			String status,
			int priority) {
	}

	public record State(
			String seedOrigin,
			String finalOrigin,
			int maxPages,
			int maxDepth,
			int maxRequests,
			long maxTransferredBytes,
			int maxDiscoveredUrls,
			int maxQueryVariantsPerPath,
			boolean includeSubdomains,
			boolean respectRobots,
			int requestsUsed,
			long transferredBytes,
			boolean robotsIncomplete,
			boolean sitemapIncomplete,
			boolean duplicateExpansionStopped) {
	}

	private record Existing(
			UUID id,
			String status,
			UUID pageId,
			Integer statusCode,
			String finalUrl,
			boolean redirected) {
	}
}
