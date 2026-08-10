package dev.siteprobe.api.scan.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import dev.siteprobe.api.TestcontainersConfiguration;
import dev.siteprobe.api.httpfetch.HttpTransport;
import dev.siteprobe.api.httpfetch.HttpTransportErrorCode;
import dev.siteprobe.api.httpfetch.HttpTransportException;
import dev.siteprobe.api.httpfetch.HttpTransportResponse;
import dev.siteprobe.api.httpfetch.TransportHeader;
import dev.siteprobe.api.scan.domain.ScanConfig;
import dev.siteprobe.api.scan.domain.ScanConfig.Viewport;
import dev.siteprobe.api.scan.domain.ScanProfile;
import dev.siteprobe.api.scan.domain.ScanStatus;
import dev.siteprobe.api.targetsecurity.DnsResolver;
import dev.siteprobe.api.targetsecurity.ValidatedTarget;

@Import({TestcontainersConfiguration.class, ScanOrchestrationIntegrationTests.WorkerTestConfiguration.class})
@AutoConfigureMockMvc
@SpringBootTest(properties = {
		"siteprobe.worker.poll-interval=1h",
		"siteprobe.worker.initial-delay=1h",
		"siteprobe.worker.initial-retry-delay=0s",
		"siteprobe.worker.max-retry-delay=0s"
})
class ScanOrchestrationIntegrationTests {

	private static final InetAddress PUBLIC_ADDRESS = address("93.184.216.34");

	@Autowired
	private ScanSubmissionService submissionService;

	@Autowired
	private ScanCancellationService cancellationService;

	@Autowired
	private ScanTaskClaimService claimService;

	@Autowired
	private SeedFetchWorker worker;

	@Autowired
	private TestHttpTransport transport;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private MockMvc mockMvc;

	@BeforeEach
	void cleanDatabase() {
		jdbcTemplate.execute("TRUNCATE TABLE http_observation, artifact, scan CASCADE");
		transport.reset();
	}

	@Test
	void executesSeedFetchAndPersistsEvidenceEndToEnd() throws Exception {
		AcceptedScan accepted = submissionService.submit("https://example.com/path", config());

		assertThat(accepted.status()).isEqualTo(ScanStatus.QUEUED);
		assertThat(accepted.cancelToken()).hasSize(43);
		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("QUEUED");
		assertThat(value("SELECT status FROM scan_task WHERE scan_id = ?", accepted)).isEqualTo("READY");

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM scan_task WHERE scan_id = ? AND status = 'SUCCEEDED'",
				Integer.class, accepted.scanId().value())).isEqualTo(2);
		assertThat(value("SELECT normalized_url FROM scan WHERE id = ?", accepted))
			.isEqualTo("https://example.com/path");
		assertThat(count("http_observation")).isEqualTo(1);
		assertThat(count("page")).isEqualTo(1);
		assertThat(count("dom_observation")).isEqualTo(1);
		assertThat(count("finding")).isEqualTo(65);
		assertThat(count("finding_evidence")).isGreaterThanOrEqualTo(65);
		assertThat(count("crawl_site_fact")).isEqualTo(38);
		assertThat(transport.calls()).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("""
				SELECT classification FROM finding
				WHERE scan_id = ? AND rule_id = 'seo.sitemap.missing'
				""", String.class, accepted.scanId().value())).isEqualTo("NOT_APPLICABLE");
		assertThat(jdbcTemplate.queryForObject("""
				SELECT classification FROM finding
				WHERE scan_id = ? AND rule_id = 'crawl.duplicate.title'
				""", String.class, accepted.scanId().value())).isEqualTo("NOT_APPLICABLE");

		mockMvc.perform(get("/api/v1/scans/{scanId}/findings", accepted.scanId().value())
				.param("category", "ACCESSIBILITY")
				.param("limit", "2"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.scanId").value(accepted.scanId().toString()))
			.andExpect(jsonPath("$.total").value(6))
			.andExpect(jsonPath("$.limit").value(2))
			.andExpect(jsonPath("$.items.length()").value(2))
			.andExpect(jsonPath("$.items[0].evidence[0].type").value("DOM_NODE"));
	}

	@Test
	void crawlsInternalPagesBreadthFirstWithinPageAndDepthBudgets() throws Exception {
		transport.page("/", """
				<html><body>
				<a href="/a">A</a>
				<a href="/a#section">A fragment</a>
				<a href="/b">B</a>
				<a href="https://outside.example/page">External</a>
				<a href="mailto:hello@example.com">Email</a>
				</body></html>
				""");
		transport.page("/a", "<html><body><a href='/deep'>Deep</a></body></html>");
		transport.page("/b", "<html><body>B</body></html>");

		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(count("page")).isEqualTo(2);
		assertThat(count("dom_observation")).isEqualTo(2);
		assertThat(count("finding")).isEqualTo(92);
		assertThat(count("crawl_url")).isEqualTo(4);
		assertThat(count("link_edge")).isEqualTo(6);
		assertThat(transport.calls()).isEqualTo(4);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_url WHERE status = 'FETCHED'", Integer.class)).isEqualTo(2);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_url WHERE status = 'SKIPPED_BUDGET'", Integer.class)).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_url WHERE status = 'SKIPPED_DEPTH'", Integer.class)).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM link_edge WHERE status = 'RESOLVED'", Integer.class)).isEqualTo(3);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM link_edge WHERE status = 'SKIPPED_SCOPE'", Integer.class)).isZero();
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM link_edge WHERE status = 'INVALID'", Integer.class)).isEqualTo(1);

		mockMvc.perform(get("/api/v1/scans/{scanId}", accepted.scanId().value()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.coverage.discoveredUrls").value(4))
			.andExpect(jsonPath("$.coverage.crawledPages").value(2))
			.andExpect(jsonPath("$.coverage.failedPages").value(0));
	}

	@Test
	void keepsUsefulSeedResultsAndMarksPartialWhenAChildPageFails() throws Exception {
		transport.page("/", "<html><body><a href='/broken'>Broken</a></body></html>");
		transport.failPath("/broken");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("PARTIAL");
		assertThat(count("page")).isEqualTo(1);
		assertThat(count("finding")).isEqualTo(65);
		assertThat(count("crawl_url")).isEqualTo(2);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_url WHERE status = 'FAILED'", Integer.class)).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM link_edge WHERE status = 'FAILED'", Integer.class)).isEqualTo(1);

		mockMvc.perform(get("/api/v1/scans/{scanId}", accepted.scanId().value()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("PARTIAL"))
			.andExpect(jsonPath("$.coverage.discoveredUrls").value(2))
			.andExpect(jsonPath("$.coverage.crawledPages").value(1))
			.andExpect(jsonPath("$.coverage.failedPages").value(1));
	}

	@Test
	void retriesAnIndependentPageTaskWithoutRestartingTheSeed() {
		transport.page("/", "<html><body><a href='/flaky'>Flaky</a></body></html>");
		transport.page("/flaky", "<html><body>Recovered</body></html>");
		transport.failPathOnce("/flaky");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(count("page")).isEqualTo(2);
		assertThat(jdbcTemplate.queryForObject("""
				SELECT COUNT(*) FROM scan_task
				WHERE scan_id = ? AND task_type = 'CRAWL_PAGE'
				  AND status = 'SUCCEEDED' AND attempt = 1
				""", Integer.class, accepted.scanId().value())).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("""
				SELECT COUNT(*) FROM scan_task
				WHERE scan_id = ? AND task_type = 'SEED_VALIDATE_FETCH'
				  AND status = 'SUCCEEDED' AND attempt = 0
				""", Integer.class, accepted.scanId().value())).isEqualTo(1);
		assertThat(transport.requestedPaths()).containsExactly(
				"/", "/sitemap.xml", "/flaky", "/flaky");
	}

	@Test
	void limitsQueryVariantsInTheDurableFrontier() {
		transport.page("/", """
				<html><body>
				<a href='/facet?color=red'>Red</a>
				<a href='/facet?color=blue'>Blue</a>
				<a href='/facet?color=green'>Green</a>
				<a href='/facet?color=black'>Black</a>
				<a href='/facet?color=white'>White</a>
				</body></html>
				""");
		transport.page("/facet", "<html><body>Facet</body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(10, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_url WHERE status = 'FETCHED'", Integer.class)).isEqualTo(4);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_url WHERE status = 'SKIPPED_TRAP'", Integer.class)).isEqualTo(2);
		assertThat(jdbcTemplate.queryForObject("""
				SELECT classification FROM finding
				WHERE scan_id = ? AND rule_id = 'crawl.trap.query-explosion'
				""", String.class, accepted.scanId().value())).isEqualTo("WARNING");
		assertThat(jdbcTemplate.queryForObject("""
				SELECT accepted_count FROM crawl_pattern_budget
				WHERE scan_id = ? AND pattern_type = 'QUERY_PATH'
				""", Integer.class, accepted.scanId().value())).isEqualTo(5);
	}

	@Test
	void consolidatesCrossPageCanonicalDuplicateAndFragmentRules() {
		transport.page("/", """
				<html><head><title>Seed</title></head><body>
				<a href='/a#missing'>A</a><a href='/b'>B</a>
				</body></html>
				""");
		transport.page("/a", """
				<html><head><title>Shared title</title>
				<meta name='description' content='Shared description'>
				<link rel='canonical' href='https://example.com/b'></head>
				<body><h1>Shared heading</h1><a href='/b'>B</a></body></html>
				""");
		transport.page("/b", """
				<html><head><title>Shared title</title>
				<meta name='description' content='Shared description'>
				<link rel='canonical' href='https://example.com/a'></head>
				<body><h1>Shared heading</h1><a href='/a'>A</a></body></html>
				""");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(3, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_site_fact WHERE scan_id = ?",
				Integer.class, accepted.scanId().value())).isEqualTo(38);
		assertThat(jdbcTemplate.queryForObject("""
				SELECT COUNT(*) FROM finding
				WHERE scan_id = ? AND page_id IS NULL
				""", Integer.class, accepted.scanId().value())).isEqualTo(38);
		assertThat(jdbcTemplate.queryForList("""
				SELECT rule_id FROM finding
				WHERE scan_id = ? AND classification NOT IN ('PASSED', 'NOT_APPLICABLE')
				  AND rule_id IN (
				    'crawl.canonical.cycle', 'crawl.duplicate.title',
				    'crawl.duplicate.description', 'crawl.duplicate.h1',
				    'crawl.fragment.missing'
				  ) ORDER BY rule_id
				""", String.class, accepted.scanId().value())).containsExactly(
				"crawl.canonical.cycle",
				"crawl.duplicate.description",
				"crawl.duplicate.h1",
				"crawl.duplicate.title",
				"crawl.fragment.missing");
		assertThat(jdbcTemplate.queryForObject("""
				SELECT COUNT(*)
				FROM finding_evidence evidence
				JOIN finding ON finding.id = evidence.finding_id
				WHERE finding.scan_id = ? AND finding.page_id IS NULL
				  AND evidence.evidence_type = 'CRAWL_GRAPH'
				""", Integer.class, accepted.scanId().value())).isEqualTo(38);
	}

	@Test
	void doesNotTreatReciprocalNextAndPreviousLinksAsAPaginationLoop() {
		transport.page("/", """
				<html><body><a rel='next' href='/page-2'>Next</a></body></html>
				""");
		transport.page("/page-2", """
				<html><body><a rel='prev' href='/'>Previous</a></body></html>
				""");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(jdbcTemplate.queryForObject("""
				SELECT classification FROM finding
				WHERE scan_id = ? AND rule_id = 'crawl.pagination.loop'
				""", String.class, accepted.scanId().value())).isEqualTo("PASSED");
	}

	@Test
	void keepsBrokenStatusForLinksToAnAlreadyFetchedTarget() {
		transport.sitemap("/sitemap.xml", """
				<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
				  <url><loc>https://example.com/bad</loc></url>
				</urlset>
				""");
		transport.page("/", "<html><body><a href='/bad'>Bad</a><a href='/later'>Later</a></body></html>");
		transport.response("/bad", 404, "text/html", "<html><body>Missing</body></html>");
		transport.page("/later", "<html><body><a href='/bad'>Bad again</a></body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(3, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(jdbcTemplate.queryForObject("""
				SELECT COUNT(*) FROM link_edge
				WHERE scan_id = ? AND normalized_target_key = 'https://example.com/bad'
				  AND status = 'BROKEN'
				""", Integer.class, accepted.scanId().value())).isEqualTo(2);
	}

	@Test
	void reportsTheTotalAffectedCountWhenEvidenceExamplesAreCapped() {
		StringBuilder links = new StringBuilder("<html><body>");
		for (int index = 0; index < 12; index++) {
			links.append("<a rel='nofollow' href='/private-").append(index).append("'>Private</a>");
		}
		links.append("</body></html>");
		transport.page("/", links.toString());
		AcceptedScan accepted = submissionService.submit("https://example.com/", config());

		assertThat(worker.runOnce()).isTrue();

		assertThat(jdbcTemplate.queryForObject("""
				SELECT (evidence.data->>'affectedCount')::integer
				FROM finding_evidence evidence
				JOIN finding ON finding.id = evidence.finding_id
				WHERE finding.scan_id = ? AND finding.rule_id = 'crawl.internal-link.nofollow'
				""", Integer.class, accepted.scanId().value())).isEqualTo(12);
		assertThat(jdbcTemplate.queryForObject("""
				SELECT jsonb_array_length(evidence.data->'examples')
				FROM finding_evidence evidence
				JOIN finding ON finding.id = evidence.finding_id
				WHERE finding.scan_id = ? AND finding.rule_id = 'crawl.internal-link.nofollow'
				""", Integer.class, accepted.scanId().value())).isEqualTo(10);
	}

	@Test
	void keepsDomRulesNotApplicableForANonHtmlSeed() {
		transport.response("/", 200, "application/pdf", "%PDF-1.7");
		AcceptedScan accepted = submissionService.submit("https://example.com/", config());

		assertThat(worker.runOnce()).isTrue();

		assertThat(jdbcTemplate.queryForObject("""
				SELECT classification FROM finding
				WHERE scan_id = ? AND rule_id = 'infra.http.content-type-not-html'
				""", String.class, accepted.scanId().value())).isEqualTo("WARNING");
		assertThat(jdbcTemplate.queryForObject("""
				SELECT classification FROM finding
				WHERE scan_id = ? AND rule_id = 'seo.title.missing'
				""", String.class, accepted.scanId().value())).isEqualTo("NOT_APPLICABLE");
	}

	@Test
	void deduplicatesTheRedirectFinalTargetInTheFrontier() {
		transport.redirect("/start", "https://www.example.com/");
		transport.page("/", """
				<html><body>
				<a href='https://www.example.com/'>Home</a>
				<a href='/child'>Child</a>
				</body></html>
				""");
		transport.page("/child", "<html><body>Child</body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/start", crawlConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(value("SELECT normalized_url FROM scan WHERE id = ?", accepted))
			.isEqualTo("https://www.example.com/");
		assertThat(count("page")).isEqualTo(2);
		assertThat(count("crawl_url")).isEqualTo(2);
		assertThat(count("link_edge")).isEqualTo(2);
		assertThat(transport.calls()).isEqualTo(4);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_url WHERE normalized_key = 'https://www.example.com/'",
				Integer.class)).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("""
				SELECT COUNT(*)
				FROM link_edge edge
				JOIN crawl_url seed ON seed.page_id = edge.resolved_page_id
				WHERE edge.normalized_target_key = 'https://www.example.com/'
				  AND seed.source_type = 'SEED'
				""", Integer.class)).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("""
				SELECT COUNT(*)
				FROM link_edge edge
				JOIN crawl_url target ON target.page_id = edge.resolved_page_id
				WHERE edge.normalized_target_key = 'https://www.example.com/'
				  AND target.source_type = 'LINK'
				""", Integer.class)).isZero();
	}

	@Test
	void appliesRobotsRulesPersistsTheMatchedDirectiveAndReportsCoverage() throws Exception {
		transport.robots("""
				Sitemap: https://example.com/sitemap.xml
				User-agent: *
				Disallow: /

				User-agent: SiteProbeBot
				Disallow: /private
				Allow: /private/public
				""");
		transport.sitemap("/sitemap.xml", emptyUrlset());
		transport.page("/", """
				<html><body>
				<a href='/allowed'>Allowed</a>
				<a href='/private'>Private</a>
				<a href='/private/public'>Public exception</a>
				</body></html>
				""");
		transport.page("/allowed", "<html><body>Allowed</body></html>");
		transport.page("/private/public", "<html><body>Public</body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", robotsConfig(4, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(count("page")).isEqualTo(3);
		assertThat(count("finding")).isEqualTo(119);
		assertThat(count("robots_observation")).isEqualTo(1);
		assertThat(count("robots_sitemap_directive")).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_url WHERE status = 'SKIPPED_ROBOTS'",
				Integer.class)).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("""
				SELECT robots_rule
				FROM crawl_url
				WHERE normalized_key = 'https://example.com/private'
				""", String.class)).isEqualTo("Disallow: /private");
		assertThat(transport.requestedPaths())
			.containsExactly("/", "/robots.txt", "/sitemap.xml", "/allowed", "/private/public")
			.doesNotContain("/private");

		mockMvc.perform(get("/api/v1/scans/{scanId}", accepted.scanId().value()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.coverage.discoveredUrls").value(4))
			.andExpect(jsonPath("$.coverage.crawledPages").value(3))
			.andExpect(jsonPath("$.coverage.skippedByRobots").value(1));
	}

	@Test
	void analyzesADisallowedSeedWithANote() {
		transport.robots("User-agent: *\nDisallow: /");
		transport.page("/", "<html><body>Seed</body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", robotsConfig(1, 0));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(count("page")).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT robots_allowed FROM crawl_url WHERE source_type = 'SEED'",
				Boolean.class)).isFalse();
		assertThat(jdbcTemplate.queryForObject(
				"SELECT reason FROM crawl_url WHERE source_type = 'SEED'",
				String.class)).contains("analyzed despite").contains("Disallow: /");
	}

	@Test
	void marksPartialAndFailsClosedWhenRobotsIsUnavailable() throws Exception {
		transport.response("/robots.txt", 503, "text/plain", "unavailable");
		transport.page("/", "<html><body><a href='/child'>Child</a></body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", robotsConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("PARTIAL");
		assertThat(count("page")).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM robots_observation", String.class)).isEqualTo("UNREACHABLE");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM crawl_url WHERE normalized_key = 'https://example.com/child'",
				String.class)).isEqualTo("SKIPPED_ROBOTS");
		assertThat(transport.requestedPaths()).containsExactly("/", "/robots.txt", "/sitemap.xml");

		mockMvc.perform(get("/api/v1/scans/{scanId}", accepted.scanId().value()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("PARTIAL"))
			.andExpect(jsonPath("$.coverage.skippedByRobots").value(1));
	}

	@Test
	void treatsARobots4xxAsUnavailableAndAllowsTheCrawl() {
		transport.response("/robots.txt", 404, "text/plain", "not found");
		transport.page("/", "<html><body><a href='/child'>Child</a></body></html>");
		transport.page("/child", "<html><body>Child</body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", robotsConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(count("page")).isEqualTo(2);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM robots_observation", String.class)).isEqualTo("UNAVAILABLE");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT robots_allowed FROM crawl_url WHERE normalized_key = 'https://example.com/child'",
				Boolean.class)).isTrue();
	}

	@Test
	void usesParseableRulesAndMarksPartialForAnInvalidRobotsContentType() {
		transport.response(
				"/robots.txt", 200, "text/html", "User-agent: *\nDisallow: /private");
		transport.page("/", "<html><body><a href='/private'>Private</a></body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", robotsConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("PARTIAL");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM robots_observation", String.class)).isEqualTo("INVALID");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT error_code FROM robots_observation", String.class))
			.isEqualTo("ROBOTS_CONTENT_TYPE_INVALID");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM crawl_url WHERE normalized_key = 'https://example.com/private'",
				String.class)).isEqualTo("SKIPPED_ROBOTS");
	}

	@Test
	void blocksARedirectTargetDisallowedByRobotsBeforeFetchingIt() {
		transport.robots("User-agent: SiteProbeBot\nDisallow: /private");
		transport.page("/", "<html><body><a href='/go'>Go</a></body></html>");
		transport.redirect("/go", "https://example.com/private");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", robotsConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM crawl_url WHERE normalized_key = 'https://example.com/go'",
				String.class)).isEqualTo("SKIPPED_ROBOTS");
		assertThat(transport.requestedPaths())
			.containsExactly("/", "/robots.txt", "/sitemap.xml", "/go")
			.doesNotContain("/private");
	}

	@Test
	void keepsBinaryLinkEvidenceWithoutCreatingDomOrFindings() {
		transport.page("/", "<html><body><a href='/manual.pdf'>Manual</a></body></html>");
		transport.response("/manual.pdf", 200, "application/pdf", "binary-payload");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(count("http_observation")).isEqualTo(3);
		assertThat(count("page")).isEqualTo(1);
		assertThat(count("dom_observation")).isEqualTo(1);
		assertThat(count("finding")).isEqualTo(65);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM crawl_url WHERE normalized_key = 'https://example.com/manual.pdf'",
				String.class)).isEqualTo("SKIPPED_CONTENT_TYPE");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM link_edge WHERE normalized_target_key = 'https://example.com/manual.pdf'",
				String.class)).isEqualTo("SKIPPED_CONTENT_TYPE");
	}

	@Test
	void discoversSitemapIndexesBeforeLinksAndPersistsEntryDecisions() throws Exception {
		transport.robots("""
				Sitemap: https://example.com/sitemap-index.xml
				User-agent: *
				Allow: /
				""");
		transport.sitemap("/sitemap-index.xml", """
				<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
				  <sitemap><loc>https://example.com/pages.xml</loc></sitemap>
				  <sitemap><loc>https://outside.example/external.xml</loc></sitemap>
				</sitemapindex>
				""");
		transport.sitemap("/pages.xml", """
				<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
				  <url><loc>https://example.com/</loc></url>
				  <url><loc>https://example.com/from-sitemap</loc><lastmod>2026-08-10</lastmod></url>
				  <url><loc>https://example.com/second</loc></url>
				  <url><loc>https://outside.example/page</loc></url>
				  <url><loc>mailto:invalid@example.com</loc></url>
				</urlset>
				""");
		transport.page("/", "<html><body><a href='/linked'>Linked</a></body></html>");
		transport.page("/from-sitemap", "<html><body>From sitemap</body></html>");
		transport.page("/second", "<html><body>Second sitemap page</body></html>");
		transport.page("/linked", "<html><body>Linked</body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", robotsConfig(3, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(count("sitemap_observation")).isEqualTo(3);
		assertThat(count("sitemap_entry")).isEqualTo(7);
		assertThat(count("page")).isEqualTo(3);
		assertThat(count("finding")).isEqualTo(119);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_url WHERE source_type = 'SITEMAP' AND status = 'FETCHED'",
				Integer.class)).isEqualTo(2);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM crawl_url WHERE source_type = 'SITEMAP' AND sitemap_observation_id IS NOT NULL",
				Integer.class)).isEqualTo(2);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM sitemap_entry WHERE status = 'SKIPPED_SCOPE'",
				Integer.class)).isEqualTo(2);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM sitemap_entry WHERE status = 'SKIPPED_INVALID'",
				Integer.class)).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT last_modified FROM sitemap_entry WHERE normalized_key = 'https://example.com/from-sitemap'",
				String.class)).isEqualTo("2026-08-10");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM crawl_url WHERE normalized_key = 'https://example.com/linked'",
				String.class)).isEqualTo("SKIPPED_BUDGET");
		assertThat(transport.requestedPaths()).containsExactly(
				"/", "/robots.txt", "/sitemap-index.xml", "/sitemap.xml", "/pages.xml",
				"/from-sitemap", "/second");

		mockMvc.perform(get("/api/v1/scans/{scanId}", accepted.scanId().value()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.coverage.discoveredUrls").value(4))
			.andExpect(jsonPath("$.coverage.crawledPages").value(3));
	}

	@Test
	void discoversPagesFromAGzipSitemap() throws Exception {
		transport.sitemapBytes("/sitemap.xml", "application/gzip", gzip("""
				<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
				  <url><loc>https://example.com/compressed</loc></url>
				</urlset>
				"""));
		transport.page("/", "<html><body>Seed</body></html>");
		transport.page("/compressed", "<html><body>Compressed sitemap</body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(count("page")).isEqualTo(2);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM sitemap_observation", String.class)).isEqualTo("AVAILABLE");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT source_type FROM crawl_url WHERE normalized_key = 'https://example.com/compressed'",
				String.class)).isEqualTo("SITEMAP");
		assertThat(transport.requestedPaths()).containsExactly("/", "/sitemap.xml", "/compressed");
	}

	@Test
	void stopsNestedSitemapIndexesAtTheConfiguredDepth() {
		transport.robots("""
				Sitemap: https://example.com/level-0.xml
				User-agent: *
				Allow: /
				""");
		transport.sitemap("/level-0.xml", sitemapIndex("https://example.com/level-1.xml"));
		transport.sitemap("/level-1.xml", sitemapIndex("https://example.com/level-2.xml"));
		transport.sitemap("/level-2.xml", sitemapIndex("https://example.com/level-3.xml"));
		transport.sitemap("/level-3.xml", emptyUrlset());
		transport.page("/", "<html><body>Seed</body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", robotsConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM sitemap_entry WHERE status = 'SKIPPED_NESTING'",
				Integer.class)).isEqualTo(1);
		assertThat(transport.requestedPaths())
			.containsExactly(
					"/", "/robots.txt", "/level-0.xml", "/sitemap.xml",
					"/level-1.xml", "/level-2.xml")
			.doesNotContain("/level-3.xml");
	}

	@Test
	void rejectsUnsafeSitemapXmlAndKeepsTheSeedAsPartial() {
		transport.sitemap("/sitemap.xml", """
				<?xml version="1.0"?>
				<!DOCTYPE urlset [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
				<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
				  <url><loc>&xxe;</loc></url>
				</urlset>
				""");
		transport.page("/", "<html><body>Seed</body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("PARTIAL");
		assertThat(count("page")).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM sitemap_observation", String.class)).isEqualTo("INVALID");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT error_code FROM sitemap_observation", String.class)).startsWith("SITEMAP_XML_");
	}

	@Test
	void blocksAnOutOfScopeSitemapRedirectBeforeFetchingIt() {
		transport.redirect("/sitemap.xml", "https://outside.example/sitemap.xml");
		transport.page("/", "<html><body>Seed</body></html>");
		AcceptedScan accepted = submissionService.submit(
				"https://example.com/", crawlConfig(2, 1));

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("PARTIAL");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM sitemap_observation", String.class)).isEqualTo("SKIPPED_SCOPE");
		assertThat(transport.requestedPaths())
			.containsExactly("/", "/sitemap.xml")
			.doesNotContain("/outside");
	}

	@Test
	void retriesTransientTransportFailureThenCompletes() {
		transport.failNextRequest();
		AcceptedScan accepted = submissionService.submit("https://example.com/", config());

		assertThat(worker.runOnce()).isTrue();
		assertThat(value("SELECT status FROM scan_task WHERE scan_id = ?", accepted)).isEqualTo("RETRY_WAIT");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT attempt FROM scan_task WHERE scan_id = ?",
				Integer.class,
				accepted.scanId().value())).isEqualTo(1);
		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("VALIDATING");

		assertThat(worker.runOnce()).isTrue();
		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("COMPLETED");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM scan_task WHERE scan_id = ? AND status = 'SUCCEEDED'",
				Integer.class, accepted.scanId().value())).isEqualTo(2);
		assertThat(transport.calls()).isEqualTo(2);
	}

	@Test
	void cancellationPreventsQueuedTaskExecution() {
		AcceptedScan accepted = submissionService.submit("https://example.com/", config());

		cancellationService.cancel(accepted.scanId(), accepted.cancelToken());

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("CANCELLED");
		assertThat(value("SELECT status FROM scan_task WHERE scan_id = ?", accepted)).isEqualTo("CANCELLED");
		assertThat(worker.runOnce()).isFalse();
		assertThat(transport.calls()).isZero();
	}

	@Test
	void concurrentWorkersClaimATaskOnlyOnce() throws Exception {
		submissionService.submit("https://example.com/", config());
		int contenders = 4;
		CountDownLatch start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(contenders)) {
			var claims = java.util.stream.IntStream.range(0, contenders)
				.mapToObj(index -> executor.submit(() -> {
					start.await(5, TimeUnit.SECONDS);
					return claimService.claimNext("worker-" + index);
				}))
				.toList();
			start.countDown();
			long claimed = 0;
			for (var claim : claims) {
				if (claim.get(10, TimeUnit.SECONDS).isPresent()) {
					claimed++;
				}
			}
			assertThat(claimed).isEqualTo(1);
		}
	}

	@Test
	void reclaimsTaskAfterWorkerLeaseExpires() {
		AcceptedScan accepted = submissionService.submit("https://example.com/", config());
		ClaimedScanTask firstClaim = claimService.claimNext("worker-that-stopped").orElseThrow();
		jdbcTemplate.update(
				"UPDATE scan_task SET started_at = ? WHERE id = ?",
				Timestamp.from(Instant.now().minus(Duration.ofMinutes(3))),
				firstClaim.taskId());

		ClaimedScanTask recovered = claimService.claimNext("replacement-worker").orElseThrow();

		assertThat(recovered.taskId()).isEqualTo(firstClaim.taskId());
		assertThat(recovered.attempt()).isEqualTo(1);
		assertThat(value("SELECT worker_id FROM scan_task WHERE scan_id = ?", accepted))
			.isEqualTo("replacement-worker");
	}

	@Test
	void rejectsPrivateSeedTargetAsTerminalFailure() {
		AcceptedScan accepted = submissionService.submit("http://127.0.0.1/", config());

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("FAILED");
		assertThat(value("SELECT error_code FROM scan WHERE id = ?", accepted))
			.isEqualTo("TARGET_NOT_PUBLIC");
		assertThat(value("SELECT status FROM scan_task WHERE scan_id = ?", accepted)).isEqualTo("FAILED");
		assertThat(transport.calls()).isZero();
	}

	@Test
	void preservesPartialEvidenceWhenRedirectTargetIsRejected() {
		transport.redirectNextRequestToPrivateTarget();
		AcceptedScan accepted = submissionService.submit("https://example.com/", config());

		assertThat(worker.runOnce()).isTrue();

		assertThat(value("SELECT status FROM scan WHERE id = ?", accepted)).isEqualTo("FAILED");
		assertThat(value("SELECT error_code FROM scan WHERE id = ?", accepted))
			.isEqualTo("REDIRECT_REJECTED");
		assertThat(count("http_observation")).isEqualTo(1);
		assertThat(transport.calls()).isEqualTo(1);
	}

	private String value(String sql, AcceptedScan accepted) {
		return jdbcTemplate.queryForObject(sql, String.class, accepted.scanId().value());
	}

	private int count(String table) {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
	}

	private static ScanConfig config() {
		return new ScanConfig(
				ScanProfile.QUICK,
				1,
				0,
				false,
				false,
				0,
				0,
				"it-IT",
				Viewport.DESKTOP);
	}

	private static ScanConfig crawlConfig(int maxPages, int maxDepth) {
		return new ScanConfig(
				ScanProfile.CUSTOM,
				maxPages,
				maxDepth,
				false,
				false,
				0,
				0,
				"it-IT",
				Viewport.DESKTOP);
	}

	private static ScanConfig robotsConfig(int maxPages, int maxDepth) {
		return new ScanConfig(
				ScanProfile.CUSTOM,
				maxPages,
				maxDepth,
				true,
				false,
				0,
				0,
				"it-IT",
				Viewport.DESKTOP);
	}

	private static InetAddress address(String value) {
		try {
			return InetAddress.getByName(value);
		}
		catch (Exception exception) {
			throw new IllegalStateException(exception);
		}
	}

	private static String emptyUrlset() {
		return "<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\"/>";
	}

	private static String sitemapIndex(String location) {
		return """
				<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
				  <sitemap><loc>%s</loc></sitemap>
				</sitemapindex>
				""".formatted(location);
	}

	private static byte[] gzip(String value) throws Exception {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
			gzip.write(value.getBytes(StandardCharsets.UTF_8));
		}
		return output.toByteArray();
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class WorkerTestConfiguration {

		@Bean
		@Primary
		DnsResolver testDnsResolver() {
			return host -> List.of(host.equals("127.0.0.1") ? address("127.0.0.1") : PUBLIC_ADDRESS);
		}

		@Bean
		@Primary
		TestHttpTransport testHttpTransport() {
			return new TestHttpTransport();
		}
	}

	static final class TestHttpTransport implements HttpTransport {

		private final AtomicInteger calls = new AtomicInteger();
		private final AtomicInteger failuresRemaining = new AtomicInteger();
		private final AtomicBoolean redirectToPrivateTarget = new AtomicBoolean();
		private final Map<String, byte[]> bodies = new HashMap<>();
		private final Map<String, String> redirects = new HashMap<>();
		private final Map<String, Integer> statuses = new HashMap<>();
		private final Map<String, String> contentTypes = new HashMap<>();
		private final Set<String> failingPaths = new HashSet<>();
		private final Set<String> transientFailingPaths = new HashSet<>();
		private final List<String> requestedPaths = new ArrayList<>();

		@Override
		public HttpTransportResponse execute(ValidatedTarget target) {
			calls.incrementAndGet();
			requestedPaths.add(target.normalizedUri().getPath());
			if (failuresRemaining.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
				throw new HttpTransportException(
						HttpTransportErrorCode.CONNECT_TIMEOUT,
						"The test connection timed out.");
			}
			if (redirectToPrivateTarget.getAndSet(false)) {
				return response(target, 302, List.of(new TransportHeader("Location", "http://127.0.0.1/")));
			}
			String redirect = redirects.get(target.normalizedUri().getPath());
			if (redirect != null) {
				return response(target, 302, List.of(new TransportHeader("Location", redirect)));
			}
			if (transientFailingPaths.remove(target.normalizedUri().getPath())) {
				throw new HttpTransportException(
						HttpTransportErrorCode.CONNECT_TIMEOUT,
						"The test page timed out once.");
			}
			if (failingPaths.contains(target.normalizedUri().getPath())) {
				throw new HttpTransportException(
						HttpTransportErrorCode.CONNECTION_FAILED,
						"The test page could not be reached.");
			}
			String path = target.normalizedUri().getPath();
			return response(
					target,
					statuses.getOrDefault(path, 200),
					List.of(new TransportHeader(
							"Content-Type", contentTypes.getOrDefault(path, "text/html"))));
		}

		private HttpTransportResponse response(
				ValidatedTarget target,
				int status,
				List<TransportHeader> headers) {
			byte[] body = bodies.getOrDefault(
					target.normalizedUri().getPath(),
					"<html>ok</html>".getBytes(StandardCharsets.UTF_8));
			return new HttpTransportResponse(
					status,
					status == 200 ? "OK" : "Found",
					"HTTP/1.1",
					headers,
					body,
					false,
					body.length,
					PUBLIC_ADDRESS,
					target.normalizedUri().getPort() > 0 ? target.normalizedUri().getPort() : 443,
					Instant.now(),
					Duration.ofMillis(10),
					Optional.empty());
		}

		void failNextRequest() {
			failuresRemaining.set(1);
		}

		void redirectNextRequestToPrivateTarget() {
			redirectToPrivateTarget.set(true);
		}

		void page(String path, String body) {
			bodies.put(path, body.getBytes(StandardCharsets.UTF_8));
			contentTypes.put(path, "text/html");
		}

		void robots(String body) {
			response("/robots.txt", 200, "text/plain", body);
		}

		void response(String path, int status, String contentType, String body) {
			bodies.put(path, body.getBytes(StandardCharsets.UTF_8));
			statuses.put(path, status);
			contentTypes.put(path, contentType);
		}

		void sitemap(String path, String body) {
			response(path, 200, "application/xml", body);
		}

		void sitemapBytes(String path, String contentType, byte[] body) {
			bodies.put(path, body.clone());
			statuses.put(path, 200);
			contentTypes.put(path, contentType);
		}

		void redirect(String path, String target) {
			redirects.put(path, target);
		}

		void failPath(String path) {
			failingPaths.add(path);
		}

		void failPathOnce(String path) {
			transientFailingPaths.add(path);
		}

		int calls() {
			return calls.get();
		}

		List<String> requestedPaths() {
			return List.copyOf(requestedPaths);
		}

		void reset() {
			calls.set(0);
			failuresRemaining.set(0);
			redirectToPrivateTarget.set(false);
			bodies.clear();
			redirects.clear();
			statuses.clear();
			contentTypes.clear();
			failingPaths.clear();
			transientFailingPaths.clear();
			requestedPaths.clear();
			response("/sitemap.xml", 404, "application/xml", "not found");
		}
	}
}
