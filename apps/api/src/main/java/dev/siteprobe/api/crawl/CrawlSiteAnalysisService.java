package dev.siteprobe.api.crawl;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.configuration.SiteProbeProperties;
import dev.siteprobe.api.evidence.persistence.FetchEvidencePersistenceService;
import dev.siteprobe.api.httpfetch.FetchPurpose;
import dev.siteprobe.api.httpfetch.SecureFetchException;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.rules.EvaluatedFinding;
import dev.siteprobe.api.rules.EvaluatedFinding.Evidence;
import dev.siteprobe.api.rules.EvaluatedFinding.EvidenceType;
import dev.siteprobe.api.rules.EvaluatedFinding.Level;
import dev.siteprobe.api.rules.Finding.Classification;
import dev.siteprobe.api.rules.Finding.Severity;
import dev.siteprobe.api.rules.RuleCatalog;
import dev.siteprobe.api.rules.RuleDescriptor;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.staticanalysis.StaticAnalysisPersistenceService;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
public class CrawlSiteAnalysisService {

	private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };
	private static final int EXTERNAL_SAMPLE_LIMIT = 10;
	private static final Set<String> CROSS_PAGE_RULES = Set.of(
			"crawl.page.orphan",
			"crawl.page.no-inbound",
			"crawl.page.depth-high",
			"crawl.page.sitemap-only",
			"crawl.page.crawl-only-not-sitemap",
			"crawl.status.mixed-host-variants",
			"crawl.redirect.chain-sitewide",
			"crawl.redirect.loop-sitewide",
			"crawl.canonical.cluster-conflict",
			"crawl.canonical.cycle",
			"crawl.duplicate.title",
			"crawl.duplicate.description",
			"crawl.duplicate.h1",
			"crawl.duplicate.content",
			"crawl.near-duplicate.content",
			"crawl.template-error-cluster",
			"crawl.pagination.loop",
			"crawl.fragment.missing",
			"crawl.linkgraph.isolated-cluster");
	private static final Set<String> SITEMAP_COVERAGE_RULES = Set.of(
			"crawl.page.orphan",
			"crawl.page.sitemap-only",
			"crawl.page.crawl-only-not-sitemap");
	private static final Set<String> COVERAGE_LIMITING_STATUSES = Set.of(
			"FAILED",
			"SKIPPED_DEPTH",
			"SKIPPED_BUDGET",
			"SKIPPED_NOFOLLOW",
			"SKIPPED_TRAP",
			"SKIPPED_ROBOTS");

	private final JdbcTemplate jdbc;
	private final ObjectMapper objectMapper;
	private final Map<String, RuleDescriptor> descriptors;
	private final SiteProbeProperties properties;
	private final StaticAnalysisPersistenceService findingPersistence;
	private final FetchEvidencePersistenceService evidencePersistence;
	private final dev.siteprobe.api.httpfetch.SecureHttpFetcher fetcher;
	private final DurableCrawlStore store;

	public CrawlSiteAnalysisService(
			JdbcTemplate jdbc,
			ObjectMapper objectMapper,
			RuleCatalog catalog,
			SiteProbeProperties properties,
			StaticAnalysisPersistenceService findingPersistence,
			FetchEvidencePersistenceService evidencePersistence,
			dev.siteprobe.api.httpfetch.SecureHttpFetcher fetcher,
			DurableCrawlStore store) {
		this.jdbc = jdbc;
		this.objectMapper = objectMapper;
		this.descriptors = catalog.descriptors().stream()
			.filter(descriptor -> descriptor.scope().equals("SITE"))
			.collect(Collectors.toUnmodifiableMap(RuleDescriptor::ruleId, Function.identity()));
		this.properties = properties;
		this.findingPersistence = findingPersistence;
		this.evidencePersistence = evidencePersistence;
		this.fetcher = fetcher;
		this.store = store;
	}

	@Transactional
	public void analyzeAndPersist(ScanId scanId) {
		sampleExternalLinks(scanId);
		Snapshot snapshot = snapshot(scanId);
		Map<String, Outcome> outcomes = evaluate(snapshot);
		if (!outcomes.keySet().equals(descriptors.keySet())) {
			Set<String> missing = new HashSet<>(descriptors.keySet());
			missing.removeAll(outcomes.keySet());
			throw new IllegalStateException("Missing crawl-site rule implementations: " + missing + ".");
		}
		Instant observedAt = Instant.now();
		List<EvaluatedFinding> findings = descriptors.values().stream()
			.map(descriptor -> finding(scanId, snapshot.seedUrl(), descriptor,
					outcomes.get(descriptor.ruleId()), observedAt))
			.toList();
		for (EvaluatedFinding finding : findings) {
			persistFact(scanId, finding.ruleId(), outcomes.get(finding.ruleId()), observedAt);
		}
		findingPersistence.persistSiteFindings(findings);
	}

	private Map<String, Outcome> evaluate(Snapshot snapshot) {
		Map<String, Outcome> values = new LinkedHashMap<>();
		values.put("crawl.page-budget-reached", status(snapshot, "SKIPPED_BUDGET"));
		values.put("crawl.depth-budget-reached", status(snapshot, "SKIPPED_DEPTH"));
		values.put("crawl.trap.query-explosion", reason(snapshot, "query"));
		values.put("crawl.trap.calendar-pattern", reason(snapshot, "calendar"));
		values.put("crawl.internal-link.broken", edgeStatus(snapshot, Set.of("BROKEN", "FAILED"), false));
		values.put("crawl.internal-link.redirect", edgeStatus(snapshot, Set.of("REDIRECT"), false));
		values.put("crawl.internal-link.http", matchingEdges(snapshot,
				edge -> !edge.external() && snapshot.seedUrl().startsWith("https://")
						&& edge.targetUrl().startsWith("http://")));
		values.put("crawl.internal-link.nofollow", matchingEdges(snapshot,
				edge -> !edge.external() && !edge.followable()));
		long sampledExternal = snapshot.edges().stream()
			.filter(Edge::external).filter(edge -> !edge.status().equals("SKIPPED_SCOPE")).count();
		values.put("crawl.external-link.broken", sampledExternal == 0
				? Outcome.notApplicable("No external HTTP link was sampled within the crawl budget.")
				: edgeStatus(snapshot, Set.of("BROKEN", "FAILED"), true));

		Map<UUID, Long> inbound = snapshot.edges().stream()
			.filter(edge -> edge.resolvedPageId() != null && !edge.external())
			.collect(Collectors.groupingBy(Edge::resolvedPageId, Collectors.counting()));
		List<Node> sitemapOnly = snapshot.nodes().stream()
			.filter(node -> node.pageId() != null && node.sourceType().equals("SITEMAP"))
			.filter(node -> inbound.getOrDefault(node.pageId(), 0L) == 0).toList();
		values.put("crawl.page.orphan", nodes(sitemapOnly));
		values.put("crawl.page.no-inbound", nodes(snapshot.nodes().stream()
			.filter(node -> node.pageId() != null && !node.sourceType().equals("SEED"))
			.filter(node -> inbound.getOrDefault(node.pageId(), 0L) == 0).toList()));
		values.put("crawl.page.depth-high", nodes(snapshot.nodes().stream()
			.filter(node -> node.pageId() != null && node.depth() >= 3).toList()));
		values.put("crawl.page.sitemap-only", nodes(sitemapOnly));
		values.put("crawl.page.crawl-only-not-sitemap", nodes(snapshot.nodes().stream()
			.filter(node -> node.pageId() != null && node.sourceType().equals("LINK"))
			.filter(node -> !snapshot.sitemapKeys().contains(node.normalizedKey())).toList()));
		values.put("crawl.status.mixed-host-variants", mixedOrigins(snapshot));
		values.put("crawl.redirect.chain-sitewide", nodes(snapshot.nodes().stream()
			.filter(node -> node.redirectCount() > 2).toList()));
		values.put("crawl.redirect.loop-sitewide", nodes(snapshot.nodes().stream()
			.filter(node -> node.reason() != null
					&& node.reason().toUpperCase(Locale.ROOT).contains("REDIRECT_LOOP")).toList()));
		values.put("crawl.canonical.cluster-conflict", canonicalConflict(snapshot));
		values.put("crawl.canonical.cycle", canonicalCycle(snapshot));
		values.put("crawl.duplicate.title", duplicate(snapshot, Node::title));
		values.put("crawl.duplicate.description", duplicate(snapshot,
				node -> stringFact(node, "metaDescription")));
		values.put("crawl.duplicate.h1", duplicate(snapshot,
				node -> stringFact(node, "h1TextSha256")));
		values.put("crawl.duplicate.content", duplicate(snapshot, Node::contentSha256));
		values.put("crawl.near-duplicate.content", nearDuplicate(snapshot));
		values.put("crawl.template-error-cluster", templateCluster(snapshot));
		values.put("crawl.pagination.loop", paginationLoop(snapshot));
		values.put("crawl.fragment.missing", missingFragments(snapshot));
		values.put("crawl.linkgraph.isolated-cluster", isolatedCluster(snapshot));
		values.put("crawl.content-type.binary-linked", status(snapshot, "SKIPPED_CONTENT_TYPE"));
		values.put("crawl.robots.disallowed-linked", status(snapshot, "SKIPPED_ROBOTS"));
		values.put("seo.robots.blocked-seed", nodes(snapshot.nodes().stream()
			.filter(node -> node.sourceType().equals("SEED") && Boolean.FALSE.equals(node.robotsAllowed()))
			.toList()));
		values.put("seo.robots.invalid", observationStatus(
				snapshot, "robots_observation", Set.of("INVALID", "UNREACHABLE")));
		if (!snapshot.sitemapDiscoveryAttempted()) {
			String detail = "Sitemap discovery was not performed for this scan profile.";
			values.put("seo.sitemap.missing", Outcome.notApplicable(detail));
			values.put("seo.sitemap.invalid", Outcome.notApplicable(detail));
			values.put("seo.sitemap.url-non-200", Outcome.notApplicable(detail));
			values.put("seo.sitemap.url-noindex", Outcome.notApplicable(detail));
			values.put("seo.sitemap.url-redirect", Outcome.notApplicable(detail));
			values.put("seo.sitemap.canonical-mismatch", Outcome.notApplicable(detail));
		}
		else {
			values.put("seo.sitemap.missing", sitemapMissing(snapshot));
			values.put("seo.sitemap.invalid", observationStatus(
					snapshot, "sitemap_observation", Set.of("INVALID")));
			if (!snapshot.sitemapAvailable()) {
				String detail = "No available sitemap supplied URL facts for this rule.";
				values.put("seo.sitemap.url-non-200", Outcome.notApplicable(detail));
				values.put("seo.sitemap.url-noindex", Outcome.notApplicable(detail));
				values.put("seo.sitemap.url-redirect", Outcome.notApplicable(detail));
				values.put("seo.sitemap.canonical-mismatch", Outcome.notApplicable(detail));
			}
			else {
				values.put("seo.sitemap.url-non-200", nodes(snapshot.nodes().stream()
					.filter(node -> node.sourceType().equals("SITEMAP")
							&& node.statusCode() != null && node.statusCode() != 200).toList()));
				values.put("seo.sitemap.url-noindex", nodes(snapshot.nodes().stream()
					.filter(node -> node.sourceType().equals("SITEMAP"))
					.filter(node -> {
						String robots = stringFact(node, "metaRobots");
						return robots != null && robots.toLowerCase(Locale.ROOT).contains("noindex");
					}).toList()));
				values.put("seo.sitemap.url-redirect", nodes(snapshot.nodes().stream()
					.filter(node -> node.sourceType().equals("SITEMAP") && node.redirectCount() > 0).toList()));
				values.put("seo.sitemap.canonical-mismatch", nodes(snapshot.nodes().stream()
					.filter(node -> node.sourceType().equals("SITEMAP") && !blank(node.canonicalUrl()))
					.filter(node -> !node.canonicalUrl().equals(node.normalizedKey())
							&& !node.canonicalUrl().equals(node.finalUrl())).toList()));
			}
		}
		applyCoverage(values, snapshot);
		return Map.copyOf(values);
	}

	private void applyCoverage(Map<String, Outcome> values, Snapshot snapshot) {
		long crawledPages = snapshot.nodes().stream().filter(node -> node.pageId() != null).count();
		boolean crossPageCoverageSufficient = !snapshot.coverageLimited()
				&& (crawledPages >= 2 || snapshot.sitemapAvailable());
		for (String ruleId : CROSS_PAGE_RULES) {
			Outcome outcome = values.get(ruleId);
			if (outcome == null || outcome.issue() || outcome.classification() != null) {
				continue;
			}
			if (!crossPageCoverageSufficient) {
				values.put(ruleId, Outcome.notApplicable(
						"Cross-page coverage was insufficient to conclude that this check passed."));
			}
			else if (SITEMAP_COVERAGE_RULES.contains(ruleId) && !snapshot.sitemapAvailable()) {
				values.put(ruleId, Outcome.notApplicable(
						"No available sitemap supplied the facts required by this check."));
			}
		}
	}

	private void sampleExternalLinks(ScanId scanId) {
		List<String> targets = jdbc.queryForList("""
				SELECT DISTINCT target_url
				FROM link_edge
				WHERE scan_id = ? AND external = TRUE AND status = 'SKIPPED_SCOPE'
				  AND (target_url LIKE 'http://%' OR target_url LIKE 'https://%')
				ORDER BY target_url LIMIT ?
				""", String.class, scanId.value(), EXTERNAL_SAMPLE_LIMIT);
		for (String target : targets) {
			if (!store.networkBudgetAvailable(scanId)) {
				break;
			}
			try {
				SecureFetchResult result = fetcher.fetch(scanId, target, FetchPurpose.PAGE);
				evidencePersistence.persist(result);
				store.account(scanId, result.observations().size(), result.observations().stream()
					.mapToLong(observation -> observation.body().length).sum());
				String status = result.finalObservation().statusCode() >= 400
						? "BROKEN" : result.observations().size() > 1 ? "REDIRECT" : "RESOLVED";
				jdbc.update("""
						UPDATE link_edge SET status = ?, target_status_code = ?, target_redirected = ?
						WHERE scan_id = ? AND external = TRUE AND target_url = ?
						""", status, result.finalObservation().statusCode(),
						result.observations().size() > 1, scanId.value(), target);
			}
			catch (RuntimeException failure) {
				if (failure instanceof SecureFetchException secureFailure
						&& !secureFailure.partialObservations().isEmpty()) {
					evidencePersistence.persistPartial(
							secureFailure.partialObservations(), secureFailure.partialTlsObservations());
					store.account(scanId, secureFailure.partialObservations().size(),
							secureFailure.partialObservations().stream()
								.mapToLong(observation -> observation.body().length).sum());
				}
				jdbc.update("""
						UPDATE link_edge SET status = 'FAILED'
						WHERE scan_id = ? AND external = TRUE AND target_url = ?
						""", scanId.value(), target);
			}
		}
	}

	private Snapshot snapshot(ScanId scanId) {
		String seedUrl = jdbc.queryForObject("SELECT requested_url FROM scan WHERE id = ?",
				String.class, scanId.value());
		List<Node> nodes = jdbc.query("""
				SELECT cu.id, cu.normalized_key, cu.requested_url, cu.final_url, cu.depth,
				       cu.source_type, cu.status, cu.page_id, cu.content_sha256,
				       cu.canonical_url, cu.redirect_count, cu.reason, cu.robots_allowed,
				       cu.final_status_code,
				       dom.title, dom.facts::text AS facts_json
				FROM crawl_url cu
				LEFT JOIN dom_observation dom ON dom.page_id = cu.page_id
				WHERE cu.scan_id = ? ORDER BY cu.created_at
				""", (rs, row) -> new Node(
				rs.getObject("id", UUID.class), rs.getString("normalized_key"),
				rs.getString("requested_url"), rs.getString("final_url"), rs.getInt("depth"),
				rs.getString("source_type"), rs.getString("status"),
				rs.getObject("page_id", UUID.class), rs.getString("content_sha256"),
				rs.getString("canonical_url"), rs.getInt("redirect_count"),
				rs.getString("reason"), (Boolean) rs.getObject("robots_allowed"),
				(Integer) rs.getObject("final_status_code"), rs.getString("title"),
				map(rs.getString("facts_json"))),
				scanId.value());
		List<Edge> edges = jdbc.query("""
				SELECT source_page_id, target_url, normalized_target_key, resolved_page_id,
				       rel, followable, status, external, target_status_code,
				       target_redirected, target_fragment_hash
				FROM link_edge WHERE scan_id = ? ORDER BY created_at, position
				""", (rs, row) -> new Edge(
				rs.getObject("source_page_id", UUID.class), rs.getString("target_url"),
				rs.getString("normalized_target_key"), rs.getObject("resolved_page_id", UUID.class),
				rs.getString("rel"), rs.getBoolean("followable"), rs.getString("status"),
				rs.getBoolean("external"), (Integer) rs.getObject("target_status_code"),
				rs.getBoolean("target_redirected"), rs.getString("target_fragment_hash")),
				scanId.value());
		Set<String> sitemapKeys = new HashSet<>(jdbc.queryForList("""
				SELECT normalized_key FROM sitemap_entry
				WHERE status = 'ACCEPTED' AND normalized_key IS NOT NULL
				  AND sitemap_observation_id IN (
				    SELECT id FROM sitemap_observation WHERE scan_id = ?
				  )
				""", String.class, scanId.value()));
		Integer sitemapObservationCount = jdbc.queryForObject(
				"SELECT COUNT(*) FROM sitemap_observation WHERE scan_id = ?",
				Integer.class, scanId.value());
		Integer availableSitemaps = jdbc.queryForObject("""
				SELECT COUNT(*) FROM sitemap_observation
				WHERE scan_id = ? AND status = 'AVAILABLE'
				""", Integer.class, scanId.value());
		Boolean stateIncomplete = jdbc.queryForObject("""
				SELECT robots_incomplete OR sitemap_incomplete OR duplicate_expansion_stopped
				FROM crawl_scan_state WHERE scan_id = ?
				""", Boolean.class, scanId.value());
		boolean coverageLimited = Boolean.TRUE.equals(stateIncomplete) || nodes.stream()
			.anyMatch(node -> COVERAGE_LIMITING_STATUSES.contains(node.status()));
		UUID seedPageId = nodes.stream().filter(node -> node.sourceType().equals("SEED"))
			.map(Node::pageId).filter(java.util.Objects::nonNull).findFirst().orElse(null);
		return new Snapshot(scanId.value(), seedUrl == null ? "" : seedUrl,
				seedPageId, nodes, edges, sitemapKeys,
				sitemapObservationCount != null && sitemapObservationCount > 0,
				availableSitemaps != null && availableSitemaps > 0,
				coverageLimited);
	}

	private Outcome status(Snapshot snapshot, String status) {
		return nodes(snapshot.nodes().stream().filter(node -> node.status().equals(status)).toList());
	}

	private Outcome reason(Snapshot snapshot, String token) {
		return nodes(snapshot.nodes().stream()
			.filter(node -> node.reason() != null
					&& node.reason().toLowerCase(Locale.ROOT).contains(token)).toList());
	}

	private Outcome edgeStatus(Snapshot snapshot, Set<String> statuses, boolean external) {
		return matchingEdges(snapshot,
				edge -> edge.external() == external && statuses.contains(edge.status()));
	}

	private Outcome matchingEdges(Snapshot snapshot, java.util.function.Predicate<Edge> predicate) {
		List<Edge> matches = snapshot.edges().stream().filter(predicate).toList();
		return new Outcome(!matches.isEmpty(), null,
				matches.size() + " link edge(s) matched.",
				matches.size(),
				matches.stream().map(Edge::targetUrl).map(CrawlSiteAnalysisService::redactUrl)
					.distinct().limit(10).toList());
	}

	private Outcome nodes(List<Node> nodes) {
		return new Outcome(!nodes.isEmpty(), null,
				nodes.size() + " crawl URL(s) matched.",
				nodes.size(),
				nodes.stream().map(Node::requestedUrl).map(CrawlSiteAnalysisService::redactUrl)
					.distinct().limit(10).toList());
	}

	private Outcome mixedOrigins(Snapshot snapshot) {
		Set<String> origins = snapshot.nodes().stream().map(Node::finalUrl)
			.filter(java.util.Objects::nonNull).map(CrawlSiteAnalysisService::origin)
			.filter(java.util.Objects::nonNull).collect(Collectors.toSet());
		return new Outcome(origins.size() > 1, null,
				origins.size() + " fetched origin variant(s) were observed.",
				origins.size(),
				origins.stream().sorted().limit(10).toList());
	}

	private Outcome observationStatus(Snapshot snapshot, String table, Set<String> statuses) {
		if (!Set.of("robots_observation", "sitemap_observation").contains(table)) {
			throw new IllegalArgumentException("Unsupported observation table.");
		}
		List<String> values = jdbc.query(
				"SELECT requested_url, status FROM " + table + " WHERE scan_id = ? ORDER BY observed_at",
				(rs, row) -> statuses.contains(rs.getString("status"))
						? rs.getString("requested_url") : null,
				snapshot.scanId()).stream().filter(java.util.Objects::nonNull).toList();
		List<String> examples = values.stream().map(CrawlSiteAnalysisService::redactUrl)
			.distinct().limit(10).toList();
		return new Outcome(!values.isEmpty(), null,
				values.size() + " invalid or unreachable observation(s) matched.",
				values.size(), examples);
	}

	private Outcome sitemapMissing(Snapshot snapshot) {
		Integer available = jdbc.queryForObject("""
				SELECT COUNT(*) FROM sitemap_observation
				WHERE scan_id = ? AND status = 'AVAILABLE'
				""", Integer.class, snapshot.scanId());
		boolean missing = available == null || available == 0;
		return new Outcome(missing, null,
				missing ? "No available sitemap was discovered." : available + " sitemap document(s) were available.",
				missing ? 1 : 0, List.of());
	}

	private Outcome canonicalConflict(Snapshot snapshot) {
		Map<String, Set<String>> targetsByContent = new HashMap<>();
		Map<String, List<String>> urlsByContent = new HashMap<>();
		for (Node node : snapshot.nodes()) {
			if (blank(node.contentSha256()) || blank(node.canonicalUrl())) {
				continue;
			}
			targetsByContent.computeIfAbsent(node.contentSha256(), ignored -> new HashSet<>())
				.add(node.canonicalUrl());
			urlsByContent.computeIfAbsent(node.contentSha256(), ignored -> new ArrayList<>())
				.add(redactUrl(node.requestedUrl()));
		}
		List<String> matches = targetsByContent.entrySet().stream()
			.filter(entry -> entry.getValue().size() > 1)
			.flatMap(entry -> urlsByContent.get(entry.getKey()).stream()).distinct().toList();
		return new Outcome(!matches.isEmpty(), null,
				matches.size() + " URL example(s) belong to conflicting canonical clusters.",
				matches.size(), matches.stream().limit(10).toList());
	}

	private Outcome canonicalCycle(Snapshot snapshot) {
		Map<String, String> graph = snapshot.nodes().stream()
			.filter(node -> !blank(node.canonicalUrl()))
			.filter(node -> !node.normalizedKey().equals(node.canonicalUrl()))
			.collect(Collectors.toMap(Node::normalizedKey, Node::canonicalUrl, (left, right) -> left));
		Set<String> cyclic = cyclicStrings(graph);
		return new Outcome(!cyclic.isEmpty(), null,
				cyclic.size() + " canonical URL(s) participate in a cycle.",
				cyclic.size(),
				cyclic.stream().map(CrawlSiteAnalysisService::redactUrl).limit(10).toList());
	}

	private Outcome duplicate(Snapshot snapshot, Function<Node, String> value) {
		Map<String, List<Node>> groups = snapshot.nodes().stream()
			.filter(node -> node.pageId() != null)
			.filter(node -> !blank(value.apply(node)))
			.collect(Collectors.groupingBy(value));
		List<String> matches = groups.values().stream().filter(group -> group.size() > 1)
			.flatMap(Collection::stream).map(Node::requestedUrl).map(CrawlSiteAnalysisService::redactUrl)
			.distinct().toList();
		return new Outcome(!matches.isEmpty(), null,
				matches.size() + " URL example(s) belong to duplicate clusters.",
				matches.size(), matches.stream().limit(10).toList());
	}

	private Outcome nearDuplicate(Snapshot snapshot) {
		List<Node> nodes = snapshot.nodes().stream()
			.filter(node -> node.pageId() != null && !blank(stringFact(node, "contentSimHash")))
			.toList();
		Set<String> matches = new HashSet<>();
		for (int left = 0; left < nodes.size(); left++) {
			for (int right = left + 1; right < nodes.size(); right++) {
				Node a = nodes.get(left);
				Node b = nodes.get(right);
				if (!java.util.Objects.equals(a.contentSha256(), b.contentSha256())
						&& Long.bitCount(Long.parseUnsignedLong(stringFact(a, "contentSimHash"), 16)
								^ Long.parseUnsignedLong(stringFact(b, "contentSimHash"), 16)) <= 3) {
					matches.add(redactUrl(a.requestedUrl()));
					matches.add(redactUrl(b.requestedUrl()));
				}
			}
		}
		return new Outcome(!matches.isEmpty(), null,
				matches.size() + " near-duplicate URL example(s) were found.",
				matches.size(),
				matches.stream().limit(10).toList());
	}

	private Outcome templateCluster(Snapshot snapshot) {
		List<String> rules = jdbc.queryForList("""
				SELECT rule_id FROM finding
				WHERE scan_id = ? AND page_id IS NOT NULL
				  AND classification NOT IN ('PASSED', 'NOT_APPLICABLE')
				GROUP BY rule_id HAVING COUNT(DISTINCT page_id) >= 3
				ORDER BY rule_id
				""", String.class, snapshot.scanId());
		return new Outcome(!rules.isEmpty(), null,
				rules.size() + " repeated page rule cluster(s) were found.",
				rules.size(), rules.stream().limit(10).toList());
	}

	private Outcome paginationLoop(Snapshot snapshot) {
		Map<UUID, Set<UUID>> nextGraph = new HashMap<>();
		Map<UUID, Set<UUID>> previousGraph = new HashMap<>();
		for (Edge edge : snapshot.edges()) {
			if (edge.resolvedPageId() == null) {
				continue;
			}
			if (hasRel(edge, "next")) {
				nextGraph.computeIfAbsent(edge.sourcePageId(), ignored -> new HashSet<>())
					.add(edge.resolvedPageId());
			}
			if (hasRel(edge, "prev")) {
				previousGraph.computeIfAbsent(edge.sourcePageId(), ignored -> new HashSet<>())
					.add(edge.resolvedPageId());
			}
		}
		boolean cycle = hasUuidCycle(nextGraph) || hasUuidCycle(previousGraph);
		return new Outcome(cycle, null, cycle
				? "A same-direction pagination chain contains a cycle."
				: "No same-direction pagination cycle was found.", cycle ? 1 : 0, List.of());
	}

	private static boolean hasRel(Edge edge, String expected) {
		for (String token : edge.rel().toLowerCase(Locale.ROOT).split("\\s+")) {
			if (token.equals(expected)) {
				return true;
			}
		}
		return false;
	}

	private Outcome missingFragments(Snapshot snapshot) {
		Map<UUID, Node> byPage = snapshot.nodes().stream().filter(node -> node.pageId() != null)
			.collect(Collectors.toMap(Node::pageId, Function.identity(), (left, right) -> left));
		List<String> matches = snapshot.edges().stream()
			.filter(edge -> edge.resolvedPageId() != null && edge.targetFragmentHash() != null)
			.filter(edge -> !stringListFact(byPage.get(edge.resolvedPageId()), "fragmentHashes")
					.contains(edge.targetFragmentHash()))
			.map(Edge::targetUrl).map(CrawlSiteAnalysisService::redactUrl).distinct().toList();
		return new Outcome(!matches.isEmpty(), null,
				matches.size() + " missing-fragment URL example(s) were found.",
				matches.size(), matches.stream().limit(10).toList());
	}

	private Outcome isolatedCluster(Snapshot snapshot) {
		Set<UUID> pages = snapshot.nodes().stream().map(Node::pageId)
			.filter(java.util.Objects::nonNull).collect(Collectors.toSet());
		Map<UUID, Set<UUID>> undirected = new HashMap<>();
		pages.forEach(page -> undirected.put(page, new HashSet<>()));
		for (Edge edge : snapshot.edges()) {
			if (edge.resolvedPageId() != null && pages.contains(edge.sourcePageId())) {
				undirected.get(edge.sourcePageId()).add(edge.resolvedPageId());
				undirected.get(edge.resolvedPageId()).add(edge.sourcePageId());
			}
		}
		Set<UUID> visited = new HashSet<>();
		List<UUID> isolated = new ArrayList<>();
		for (UUID page : pages) {
			if (visited.contains(page)) {
				continue;
			}
			Set<UUID> component = component(page, undirected);
			visited.addAll(component);
			if (component.size() > 1 && !component.contains(snapshot.seedPageId())) {
				isolated.addAll(component);
			}
		}
		Map<UUID, String> urls = snapshot.nodes().stream().filter(node -> node.pageId() != null)
			.collect(Collectors.toMap(Node::pageId, Node::requestedUrl, (left, right) -> left));
		return new Outcome(!isolated.isEmpty(), null,
				isolated.size() + " page(s) belong to isolated clusters.",
				isolated.size(),
				isolated.stream().map(urls::get).map(CrawlSiteAnalysisService::redactUrl)
					.limit(10).toList());
	}

	private EvaluatedFinding finding(
			ScanId scanId,
			String seedUrl,
			RuleDescriptor descriptor,
			Outcome outcome,
			Instant observedAt) {
		Classification classification = outcome.classification() != null
				? outcome.classification()
				: outcome.issue() ? descriptor.classification() : Classification.PASSED;
		Severity severity = classification == Classification.PASSED
				|| classification == Classification.NOT_APPLICABLE
				? Severity.INFO : descriptor.defaultSeverity();
		Map<String, Object> data = Map.of(
				"affectedCount", outcome.affectedCount(),
				"examples", outcome.examples(),
				"scope", "SITE");
		Evidence evidence = new Evidence(
				EvidenceType.CRAWL_GRAPH,
				scanId.value(),
				redactUrl(seedUrl),
				null,
				outcome.detail(),
				true,
				data);
		return new EvaluatedFinding(
				UUID.randomUUID(), scanId, null, descriptor.ruleId(), descriptor.version(),
				properties.rulesetVersion(), descriptor.category(), classification, severity,
				descriptor.ruleId().equals("crawl.external-link.broken") ? Level.LOW : Level.HIGH,
				classification == Classification.PASSED ? Level.LOW : descriptor.defaultImpact(),
				descriptor.defaultEffort(), sha256(descriptor.ruleId() + "|" + scanId),
				classification == Classification.PASSED
						? "Passed: " + descriptor.titleSimple() : descriptor.titleSimple(),
				descriptor.descriptionSimple() + " " + outcome.detail(),
				descriptor.titleDeveloper(),
				descriptor.descriptionDeveloper() + " " + outcome.detail(),
				descriptor.recommendation(), redactUrl(seedUrl), observedAt,
				descriptor.references(), descriptor.fixTemplates(), List.of(evidence));
	}

	private void persistFact(ScanId scanId, String key, Outcome outcome, Instant observedAt) {
		Map<String, Object> value = Map.of(
				"matched", outcome.issue(),
				"affectedCount", outcome.affectedCount(),
				"classification", outcome.classification() == null ? "" : outcome.classification().name(),
				"detail", outcome.detail(),
				"examples", outcome.examples());
		jdbc.update("""
				INSERT INTO crawl_site_fact (scan_id, fact_key, fact_value, observed_at)
				VALUES (?, ?, CAST(? AS jsonb), ?)
				ON CONFLICT (scan_id, fact_key) DO UPDATE SET
				  fact_value = EXCLUDED.fact_value, observed_at = EXCLUDED.observed_at
				""", scanId.value(), key, json(value), Timestamp.from(observedAt));
	}

	private Map<String, Object> map(String value) {
		if (value == null) {
			return Map.of();
		}
		try {
			return objectMapper.readValue(value, MAP_TYPE);
		}
		catch (JacksonException exception) {
			throw new IllegalStateException("DOM facts could not be decoded.", exception);
		}
	}

	private String json(Object value) {
		try {
			return objectMapper.writeValueAsString(value);
		}
		catch (JacksonException exception) {
			throw new IllegalStateException("Crawl site facts could not be encoded.", exception);
		}
	}

	private static String stringFact(Node node, String key) {
		if (node == null) {
			return null;
		}
		Object value = node.facts().get(key);
		return value instanceof String string ? string : null;
	}

	private static List<String> stringListFact(Node node, String key) {
		if (node == null || !(node.facts().get(key) instanceof List<?> values)) {
			return List.of();
		}
		return values.stream().filter(String.class::isInstance).map(String.class::cast).toList();
	}

	private static Set<String> cyclicStrings(Map<String, String> graph) {
		Set<String> cyclic = new HashSet<>();
		for (String start : graph.keySet()) {
			Set<String> path = new HashSet<>();
			String current = start;
			while (current != null && graph.containsKey(current) && path.add(current)) {
				current = graph.get(current);
			}
			if (current != null && path.contains(current)) {
				cyclic.addAll(path);
			}
		}
		return cyclic;
	}

	private static boolean hasUuidCycle(Map<UUID, Set<UUID>> graph) {
		Set<UUID> visited = new HashSet<>();
		Set<UUID> active = new HashSet<>();
		for (UUID node : graph.keySet()) {
			if (cycle(node, graph, visited, active)) {
				return true;
			}
		}
		return false;
	}

	private static boolean cycle(
			UUID node, Map<UUID, Set<UUID>> graph, Set<UUID> visited, Set<UUID> active) {
		if (active.contains(node)) {
			return true;
		}
		if (!visited.add(node)) {
			return false;
		}
		active.add(node);
		for (UUID target : graph.getOrDefault(node, Set.of())) {
			if (cycle(target, graph, visited, active)) {
				return true;
			}
		}
		active.remove(node);
		return false;
	}

	private static Set<UUID> component(UUID start, Map<UUID, Set<UUID>> graph) {
		Set<UUID> result = new HashSet<>();
		ArrayDeque<UUID> queue = new ArrayDeque<>();
		queue.add(start);
		while (!queue.isEmpty()) {
			UUID current = queue.removeFirst();
			if (result.add(current)) {
				queue.addAll(graph.getOrDefault(current, Set.of()));
			}
		}
		return result;
	}

	private static String origin(String value) {
		try {
			URI uri = URI.create(value);
			return new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(), "/", null, null).toString();
		}
		catch (IllegalArgumentException | URISyntaxException exception) {
			return null;
		}
	}

	private static String redactUrl(String value) {
		if (value == null) {
			return "";
		}
		try {
			URI uri = URI.create(value);
			return new URI(uri.getScheme(), uri.getRawAuthority(), uri.getRawPath(), null, null).toString();
		}
		catch (IllegalArgumentException | URISyntaxException exception) {
			return "[redacted-url]";
		}
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank();
	}

	private static String sha256(String value) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
				.digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException(exception);
		}
	}

	private record Outcome(
			boolean issue,
			Classification classification,
			String detail,
			long affectedCount,
			List<String> examples) {

		private Outcome {
			examples = List.copyOf(examples);
		}

		private static Outcome notApplicable(String detail) {
			return new Outcome(false, Classification.NOT_APPLICABLE, detail, 0, List.of());
		}
	}

	private record Node(
			UUID id,
			String normalizedKey,
			String requestedUrl,
			String finalUrl,
			int depth,
			String sourceType,
			String status,
			UUID pageId,
			String contentSha256,
			String canonicalUrl,
			int redirectCount,
			String reason,
			Boolean robotsAllowed,
			Integer statusCode,
			String title,
			Map<String, Object> facts) {
	}

	private record Edge(
			UUID sourcePageId,
			String targetUrl,
			String normalizedTargetKey,
			UUID resolvedPageId,
			String rel,
			boolean followable,
			String status,
			boolean external,
			Integer targetStatusCode,
			boolean targetRedirected,
			String targetFragmentHash) {
	}

	private record Snapshot(
			UUID scanId,
			String seedUrl,
			UUID seedPageId,
			List<Node> nodes,
			List<Edge> edges,
			Set<String> sitemapKeys,
			boolean sitemapDiscoveryAttempted,
			boolean sitemapAvailable,
			boolean coverageLimited) {
	}
}
