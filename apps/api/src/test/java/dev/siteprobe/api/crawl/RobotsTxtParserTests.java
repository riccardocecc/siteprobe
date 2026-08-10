package dev.siteprobe.api.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class RobotsTxtParserTests {

	private static final UUID OBSERVATION_ID = UUID.randomUUID();

	private final RobotsTxtParser parser = new RobotsTxtParser();

	@Test
	void prefersSiteProbeBotAndCombinesMatchingGroups() {
		var parsed = parse("""
				User-agent: *
				Disallow: /

				User-agent: SiteProbeBot
				Disallow: /private

				User-agent: siteprobebot
				Allow: /private/public
				""");

		assertThat(parsed.appliedUserAgent()).isEqualTo("SiteProbeBot");
		assertThat(parsed.decide(OBSERVATION_ID, URI.create("https://example.com/"))).satisfies(decision -> {
			assertThat(decision.allowed()).isTrue();
			assertThat(decision.matchedDirective()).isNull();
		});
		assertThat(parsed.decide(
				OBSERVATION_ID, URI.create("https://example.com/private/page")).allowed()).isFalse();
		assertThat(parsed.decide(
				OBSERVATION_ID, URI.create("https://example.com/private/public")).allowed()).isTrue();
	}

	@Test
	void usesWildcardFallbackAndLetsAllowWinAnEqualLengthMatch() {
		var parsed = parse("""
				User-agent: *
				Disallow: /same
				Allow: /same
				""");

		RobotsDecision decision = parsed.decide(
				OBSERVATION_ID, URI.create("https://example.com/same/path"));

		assertThat(decision.allowed()).isTrue();
		assertThat(decision.matchedUserAgent()).isEqualTo("*");
		assertThat(decision.matchedDirective()).isEqualTo("Allow: /same");
	}

	@Test
	void supportsWildcardsEndAnchorsQueriesAndSitemapDirectives() {
		var parsed = parse("""
				Sitemap: https://example.com/sitemap.xml
				User-agent: *
				Disallow: /*?preview=true$
				""");

		assertThat(parsed.sitemapUrls()).containsExactly("https://example.com/sitemap.xml");
		assertThat(parsed.decide(
				OBSERVATION_ID,
				URI.create("https://example.com/page?preview=true")).allowed()).isFalse();
		assertThat(parsed.decide(
				OBSERVATION_ID,
				URI.create("https://example.com/page?preview=true&x=1")).allowed()).isTrue();
	}

	@Test
	void reportsInvalidUtf8WithoutTryingToApplyRules() {
		var parsed = parser.parse(new byte[] {(byte) 0xc3, (byte) 0x28});

		assertThat(parsed.valid()).isFalse();
		assertThat(parsed.sitemapUrls()).isEmpty();
	}

	@Test
	void normalizesPercentEncodedUnreservedOctetsForMatching() {
		var parsed = parse("User-agent: *\nDisallow: /foo/bar/baz");

		assertThat(parsed.decide(
				OBSERVATION_ID,
				URI.create("https://example.com/foo/bar/%62%61%7A")).allowed()).isFalse();
	}

	@Test
	void comparesRulePrecedenceByOctetLength() {
		var parsed = parse("""
				User-agent: *
				Disallow: /a%2Fb
				Allow: /a*bc
				""");

		RobotsDecision decision = parsed.decide(
				OBSERVATION_ID, URI.create("https://example.com/a%2Fbc"));

		assertThat(decision.allowed()).isTrue();
		assertThat(decision.matchedDirective()).isEqualTo("Allow: /a*bc");
	}

	private RobotsTxtParser.ParsedRobots parse(String value) {
		RobotsTxtParser.ParsedRobots parsed = parser.parse(value.getBytes(StandardCharsets.UTF_8));
		assertThat(parsed.valid()).isTrue();
		return parsed;
	}
}
