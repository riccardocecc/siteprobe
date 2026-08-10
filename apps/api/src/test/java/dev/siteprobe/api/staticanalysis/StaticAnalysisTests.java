package dev.siteprobe.api.staticanalysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import dev.siteprobe.api.observations.dom.StaticDomObservation;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.observations.http.ObservedHttpHeader;
import dev.siteprobe.api.rules.Finding.Classification;
import dev.siteprobe.api.rules.RuleCatalog;
import dev.siteprobe.api.rules.StaticRuleImplementations;
import dev.siteprobe.api.scan.domain.ScanId;
import tools.jackson.databind.json.JsonMapper;

class StaticAnalysisTests {

	private static final InetAddress ADDRESS = address("93.184.216.34");

	private final StaticHtmlParser parser = new StaticHtmlParser();
	private final StaticRuleEngine rules = new StaticRuleEngine(
			new RuleCatalog(new PathMatchingResourcePatternResolver(), JsonMapper.builder().build()),
			new StaticRuleImplementations());

	@Test
	void parsesMalformedHtmlWithBaseUriAndRedactsSensitiveDomEvidence() {
		HttpExchangeObservation http = observation("""
				<html lang="it"><head><title>Pagina</title></head><body>
				<h1>Titolo<form action="https://example.com/login?token=secret">
				<input value="private-value" onclick="steal()">
				""", List.of(new ObservedHttpHeader("Content-Type", "text/html; charset=utf-8", false)));

		StaticDomObservation dom = parser.parse(http);

		assertThat(dom.title()).isEqualTo("Pagina");
		assertThat(dom.language()).isEqualTo("it");
		assertThat(dom.h1Count()).isEqualTo(1);
		assertThat(dom.bodyEvidence().excerpt())
			.doesNotContain("secret", "private-value", "onclick")
			.contains("https://example.com/login");
	}

	@Test
	void evaluatesEveryInitialRuleAndKeepsPassedResults() {
		HttpExchangeObservation http = observation("""
				<!doctype html><html lang="it"><head><title>Pagina</title>
				<meta name="description" content="Descrizione">
				<meta name="viewport" content="width=device-width, initial-scale=1">
				<link rel="canonical" href="https://example.com/path"></head>
				<body><h1>Titolo</h1></body></html>
				""", List.of(
				new ObservedHttpHeader("Content-Type", "text/html", false),
				new ObservedHttpHeader("Content-Security-Policy", "default-src 'self'", false),
				new ObservedHttpHeader("Strict-Transport-Security", "max-age=31536000", false),
				new ObservedHttpHeader("X-Content-Type-Options", "nosniff", false),
				new ObservedHttpHeader("Referrer-Policy", "strict-origin-when-cross-origin", false)));
		StaticDomObservation dom = parser.parse(http);

		var target = new dev.siteprobe.api.targetsecurity.ValidatedTarget(
				http.url(), http.url(), "example.com", List.of(ADDRESS), http.observedAt());
		var fetch = new dev.siteprobe.api.httpfetch.SecureFetchResult(List.of(http), List.of(), target);
		var findings = rules.evaluate(UUID.randomUUID(), "1.0.0", fetch, dom);

		assertThat(findings).hasSize(27);
		assertThat(findings).allMatch(finding -> finding.classification() == Classification.PASSED);
		assertThat(findings).flatExtracting(finding -> finding.evidence().stream()
			.map(evidence -> evidence.type().name()).toList())
			.contains("HTTP_EXCHANGE", "HTTP_HEADER", "DOM_NODE");
	}

	@Test
	void keepsOrderedEvidenceForEveryAffectedDomNode() {
		HttpExchangeObservation http = observation("""
				<html lang="it"><head><title>Pagina</title></head><body><h1>Titolo</h1>
				<img src="one.jpg"><img src="two.jpg"></body></html>
				""", List.of(new ObservedHttpHeader("Content-Type", "text/html", false)));
		StaticDomObservation dom = parser.parse(http);
		var target = new dev.siteprobe.api.targetsecurity.ValidatedTarget(
				http.url(), http.url(), "example.com", List.of(ADDRESS), http.observedAt());
		var fetch = new dev.siteprobe.api.httpfetch.SecureFetchResult(List.of(http), List.of(), target);

		var finding = rules.evaluate(UUID.randomUUID(), "1.0.0", fetch, dom).stream()
			.filter(candidate -> candidate.ruleId().equals("a11y.image.alt-missing"))
			.findFirst().orElseThrow();

		assertThat(finding.classification()).isEqualTo(Classification.ERROR);
		assertThat(finding.evidence()).hasSize(2);
		assertThat(finding.evidence()).extracting(evidence -> evidence.selector())
			.containsExactly("html > body > img:nth-child(2)", "html > body > img:nth-child(3)");
	}

	@Test
	void doesNotEvaluateDomRulesWhenTheResponseIsNotHtml() {
		HttpExchangeObservation http = observation(
				"not an HTML document",
				List.of(new ObservedHttpHeader("Content-Type", "application/pdf", false)));
		StaticDomObservation dom = parser.parse(http);
		var target = new dev.siteprobe.api.targetsecurity.ValidatedTarget(
				http.url(), http.url(), "example.com", List.of(ADDRESS), http.observedAt());
		var fetch = new dev.siteprobe.api.httpfetch.SecureFetchResult(List.of(http), List.of(), target);

		var findings = rules.evaluate(UUID.randomUUID(), "1.0.0", fetch, dom);

		assertThat(findings).filteredOn(finding -> finding.ruleId().equals("infra.http.content-type-not-html"))
			.singleElement().extracting(finding -> finding.classification())
			.isEqualTo(Classification.WARNING);
		assertThat(findings).filteredOn(finding -> finding.ruleId().equals("seo.title.missing"))
			.singleElement().extracting(finding -> finding.classification())
			.isEqualTo(Classification.NOT_APPLICABLE);
		assertThat(findings).filteredOn(finding -> finding.ruleId().equals("a11y.image.alt-missing"))
			.singleElement().extracting(finding -> finding.classification())
			.isEqualTo(Classification.NOT_APPLICABLE);
	}

	@Test
	void attributesMetaCspEvidenceToTheDomInsteadOfAnHttpHeader() {
		HttpExchangeObservation http = observation("""
				<html lang="it"><head><title>Pagina</title>
				<meta http-equiv="Content-Security-Policy" content="default-src 'self'">
				</head><body><h1>Titolo</h1></body></html>
				""", List.of(new ObservedHttpHeader("Content-Type", "text/html", false)));
		StaticDomObservation dom = parser.parse(http);
		var target = new dev.siteprobe.api.targetsecurity.ValidatedTarget(
				http.url(), http.url(), "example.com", List.of(ADDRESS), http.observedAt());
		var fetch = new dev.siteprobe.api.httpfetch.SecureFetchResult(List.of(http), List.of(), target);

		var finding = rules.evaluate(UUID.randomUUID(), "1.0.0", fetch, dom).stream()
			.filter(candidate -> candidate.ruleId().equals("security.csp.missing"))
			.findFirst().orElseThrow();

		assertThat(finding.classification()).isEqualTo(Classification.PASSED);
		assertThat(finding.evidence()).singleElement().satisfies(evidence -> {
			assertThat(evidence.type().name()).isEqualTo("DOM_NODE");
			assertThat(evidence.selector()).isEqualTo("html > head > meta");
		});
	}

	private static HttpExchangeObservation observation(
			String html, List<ObservedHttpHeader> headers) {
		byte[] body = html.getBytes(StandardCharsets.UTF_8);
		return new HttpExchangeObservation(
				UUID.randomUUID(), ScanId.create(), 0, URI.create("https://example.com/path"),
				List.of(ADDRESS), ADDRESS, 443, Instant.parse("2026-08-03T12:00:00Z"),
				Duration.ofMillis(10), 200, "OK", "HTTP/1.1", headers, body,
				sha256(body), false, body.length);
	}

	private static String sha256(byte[] body) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
		}
		catch (Exception exception) {
			throw new IllegalStateException(exception);
		}
	}

	private static InetAddress address(String value) {
		try {
			return InetAddress.getByName(value);
		}
		catch (Exception exception) {
			throw new IllegalStateException(exception);
		}
	}
}
