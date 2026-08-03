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

import dev.siteprobe.api.observations.dom.StaticDomObservation;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.observations.http.ObservedHttpHeader;
import dev.siteprobe.api.rules.Finding.Classification;
import dev.siteprobe.api.scan.domain.ScanId;

class StaticAnalysisTests {

	private static final InetAddress ADDRESS = address("93.184.216.34");

	private final StaticHtmlParser parser = new StaticHtmlParser();
	private final StaticRuleEngine rules = new StaticRuleEngine();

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
				<!doctype html><html lang="it"><head><title>Pagina</title></head>
				<body><h1>Titolo</h1></body></html>
				""", List.of(
				new ObservedHttpHeader("Content-Type", "text/html", false),
				new ObservedHttpHeader("Content-Security-Policy", "default-src 'self'", false)));
		StaticDomObservation dom = parser.parse(http);

		var findings = rules.evaluate(UUID.randomUUID(), "1.0.0", http, dom);

		assertThat(findings).hasSize(6);
		assertThat(findings).allMatch(finding -> finding.classification() == Classification.PASSED);
		assertThat(findings).extracting(finding -> finding.evidence().type().name())
			.contains("HTTP_EXCHANGE", "HTTP_HEADER", "DOM_NODE");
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
