package dev.siteprobe.api.crawl;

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

import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.observations.http.ObservedHttpHeader;
import dev.siteprobe.api.scan.domain.ScanId;

class StaticLinkExtractorTests {

	private final StaticLinkExtractor extractor = new StaticLinkExtractor();

	@Test
	void resolvesLinksPreservesFragmentsAndHashesAnchorText() {
		HttpExchangeObservation observation = observation(
				"""
				<html><head><base href="https://example.com/base/"></head><body>
				<a href="../about#team">About the team</a>
				<a href="/private" rel="nofollow nofollow">Private</a>
				<a href="mailto:hello@example.com">Email</a>
				</body></html>
				""",
				"text/html; charset=utf-8");

		List<DiscoveredLink> links = extractor.extract(observation);

		assertThat(links).hasSize(3);
		assertThat(links.get(0).targetUrl()).isEqualTo("https://example.com/about#team");
		assertThat(links.get(0).anchorTextHash()).hasSize(64).doesNotContain("About");
		assertThat(links.get(0).followable()).isTrue();
		assertThat(links.get(1).followable()).isFalse();
		assertThat(links.get(2).targetUrl()).isEqualTo("mailto:hello@example.com");
		assertThat(links).extracting(DiscoveredLink::position).containsExactly(0, 1, 2);
	}

	@Test
	void ignoresLinksInNonHtmlResponses() {
		assertThat(extractor.extract(observation(
				"<a href='/should-not-crawl'>link</a>", "application/json"))).isEmpty();
	}

	private static HttpExchangeObservation observation(String bodyValue, String contentType) {
		byte[] body = bodyValue.getBytes(StandardCharsets.UTF_8);
		InetAddress address = address();
		return new HttpExchangeObservation(
				UUID.randomUUID(), ScanId.create(), 0, URI.create("https://example.com/path/index.html"),
				List.of(address), address, 443, Instant.parse("2026-08-10T08:00:00Z"),
				Duration.ofMillis(10), 200, "OK", "HTTP/1.1",
				List.of(new ObservedHttpHeader("Content-Type", contentType, false)),
				body, sha256(body), false, body.length);
	}

	private static String sha256(byte[] body) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
		}
		catch (Exception exception) {
			throw new IllegalStateException(exception);
		}
	}

	private static InetAddress address() {
		try {
			return InetAddress.getByName("93.184.216.34");
		}
		catch (Exception exception) {
			throw new IllegalStateException(exception);
		}
	}
}
