package dev.siteprobe.api.scan.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import dev.siteprobe.api.TestcontainersConfiguration;

@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
@SpringBootTest(properties = {
		"siteprobe.worker.poll-interval=1h",
		"siteprobe.worker.initial-delay=1h"
})
class ScanControllerIntegrationTests {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@BeforeEach
	void cleanDatabase() {
		jdbcTemplate.execute("TRUNCATE TABLE http_observation, artifact, scan CASCADE");
	}

	@Test
	void createsQueuedScanWithEffectiveLimitsAndLocation() throws Exception {
		String response = mockMvc.perform(post("/api/v1/scans")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "url": "https://example.com/path",
						  "profile": "STANDARD",
						  "options": {
						    "maxPages": 12,
						    "maxDepth": 2,
						    "browserPageBudget": 3,
						    "lighthousePageBudget": 1,
						    "locale": "it-IT",
						    "viewport": "DESKTOP"
						  }
						}
						"""))
			.andExpect(status().isAccepted())
			.andExpect(header().string("Location", org.hamcrest.Matchers.matchesPattern(
					"http://localhost:3000/api/v1/scans/[0-9a-f-]{36}")))
			.andExpect(jsonPath("$.status").value("QUEUED"))
			.andExpect(jsonPath("$.cancelToken").isString())
			.andExpect(jsonPath("$.effectiveLimits.maxPages").value(12))
			.andExpect(jsonPath("$.effectiveLimits.maxDepth").value(2))
			.andExpect(jsonPath("$.effectiveLimits.browserPageBudget").value(3))
			.andExpect(jsonPath("$.effectiveLimits.lighthousePageBudget").value(1))
			.andExpect(jsonPath("$.effectiveLimits.deadlineSeconds").value(1200))
			.andReturn()
			.getResponse()
			.getContentAsString();

		String scanId = JsonPath.read(response, "$.scanId");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT status FROM scan WHERE id = ?",
				String.class,
				UUID.fromString(scanId))).isEqualTo("QUEUED");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT config ->> 'locale' FROM scan WHERE id = ?",
				String.class,
				UUID.fromString(scanId))).isEqualTo("it-IT");
	}

	@Test
	void allowsTheConfiguredFrontendToCallTheApiAcrossOrigins() throws Exception {
		mockMvc.perform(options("/api/v1/scans")
				.header("Origin", "http://localhost:3000")
				.header("Access-Control-Request-Method", "POST")
				.header("Access-Control-Request-Headers", "Content-Type,X-Cancel-Token"))
			.andExpect(status().isOk())
			.andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3000"))
			.andExpect(header().string("Access-Control-Allow-Methods",
					org.hamcrest.Matchers.containsString("POST")))
			.andExpect(header().string("Access-Control-Allow-Headers",
					org.hamcrest.Matchers.containsStringIgnoringCase("X-Cancel-Token")));
	}

	@Test
	void returnsCurrentStatusAndAcceptsCancellation() throws Exception {
		CreatedScan scan = createQuickScan();

		mockMvc.perform(get("/api/v1/scans/{scanId}", scan.scanId()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.scanId").value(scan.scanId().toString()))
			.andExpect(jsonPath("$.status").value("QUEUED"))
			.andExpect(jsonPath("$.target.requestedUrl").value("https://example.com/"))
			.andExpect(jsonPath("$.profile").value("QUICK"))
			.andExpect(jsonPath("$.progress.stage").value("QUEUED"))
			.andExpect(jsonPath("$.progress.completedTasks").value(0))
			.andExpect(jsonPath("$.progress.plannedTasks").value(1))
			.andExpect(jsonPath("$.coverage.discoveredUrls").value(0))
			.andExpect(jsonPath("$.coverage.crawledPages").value(0));

		mockMvc.perform(delete("/api/v1/scans/{scanId}", scan.scanId())
				.header("X-Cancel-Token", scan.cancelToken()))
			.andExpect(status().isAccepted())
			.andExpect(content().string(""));

		mockMvc.perform(get("/api/v1/scans/{scanId}", scan.scanId()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("CANCELLED"))
			.andExpect(jsonPath("$.progress.completedTasks").value(1))
			.andExpect(jsonPath("$.completedAt").isString());
	}

	@Test
	void returnsContractProblemForValidationAndMalformedJson() throws Exception {
		mockMvc.perform(post("/api/v1/scans")
				.header("X-Correlation-Id", "request-correlation-42")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "url": "",
						  "profile": "CUSTOM",
						  "options": {"maxPages": 0, "locale": "not_a_locale"}
						}
						"""))
			.andExpect(status().isBadRequest())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(header().string("X-Correlation-Id", "request-correlation-42"))
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.correlationId").value("request-correlation-42"))
			.andExpect(jsonPath("$.invalidParams.length()").value(3));

		mockMvc.perform(post("/api/v1/scans")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"url":"https://example.com","profile":"NOT_A_PROFILE"}
						"""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("MALFORMED_JSON"));
	}

	@Test
	void rejectsUnknownFieldsInvalidUrisAndHardLimitViolations() throws Exception {
		mockMvc.perform(post("/api/v1/scans")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"url":"https://example.com","profile":"QUICK","unexpected":true}
						"""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("MALFORMED_JSON"));

		mockMvc.perform(post("/api/v1/scans")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"url":"example.com","profile":"QUICK"}
						"""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("TARGET_URL_INVALID"));

		mockMvc.perform(post("/api/v1/scans")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"url":"https://example.com","profile":"CUSTOM","options":{"maxPages":101}}
						"""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("SCAN_LIMIT_EXCEEDED"));
	}

	@Test
	void hidesTokenMismatchAndRejectsCancellationOfTerminalScan() throws Exception {
		CreatedScan scan = createQuickScan();

		mockMvc.perform(delete("/api/v1/scans/{scanId}", scan.scanId())
				.header("X-Cancel-Token", "x".repeat(43)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("SCAN_NOT_FOUND"));

		mockMvc.perform(delete("/api/v1/scans/{scanId}", scan.scanId())
				.header("X-Cancel-Token", scan.cancelToken()))
			.andExpect(status().isAccepted());

		mockMvc.perform(delete("/api/v1/scans/{scanId}", scan.scanId())
				.header("X-Cancel-Token", scan.cancelToken()))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("SCAN_ALREADY_TERMINAL"));
	}

	@Test
	void returnsProblemsForMissingScanAndInvalidIdentifier() throws Exception {
		mockMvc.perform(get("/api/v1/scans/{scanId}", UUID.randomUUID()))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("SCAN_NOT_FOUND"))
			.andExpect(jsonPath("$.correlationId").isString());

		mockMvc.perform(get("/api/v1/scans/not-a-uuid"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	private CreatedScan createQuickScan() throws Exception {
		String response = mockMvc.perform(post("/api/v1/scans")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"url":"https://example.com/","profile":"QUICK"}
						"""))
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.effectiveLimits.maxPages").value(1))
			.andExpect(jsonPath("$.effectiveLimits.maxDepth").value(0))
			.andReturn()
			.getResponse()
			.getContentAsString();
		return new CreatedScan(
				UUID.fromString(JsonPath.read(response, "$.scanId")),
				JsonPath.read(response, "$.cancelToken"));
	}

	private record CreatedScan(UUID scanId, String cancelToken) {
	}
}
