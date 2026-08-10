package dev.siteprobe.api.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;

import dev.siteprobe.api.crawl.SitemapObservation.SitemapDocumentKind;
import dev.siteprobe.api.crawl.SitemapObservation.SitemapEntryType;
import dev.siteprobe.api.crawl.SitemapParser.SitemapParseException;

class SitemapParserTests {

	private final SitemapParser parser = new SitemapParser();

	@Test
	void parsesUrlsetAndIgnoresExtensionLocations() {
		var parsed = parse("""
				<?xml version="1.0" encoding="UTF-8"?>
				<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"
				        xmlns:image="http://www.google.com/schemas/sitemap-image/1.1">
				  <url>
				    <loc>https://example.com/a?x=1&amp;y=2</loc>
				    <lastmod>2026-08-10</lastmod>
				    <image:image><image:loc>https://cdn.example/image.jpg</image:loc></image:image>
				  </url>
				</urlset>
				""");

		assertThat(parsed.kind()).isEqualTo(SitemapDocumentKind.URLSET);
		assertThat(parsed.compressed()).isFalse();
		assertThat(parsed.entries()).singleElement().satisfies(entry -> {
			assertThat(entry.type()).isEqualTo(SitemapEntryType.URL);
			assertThat(entry.location()).isEqualTo("https://example.com/a?x=1&y=2");
			assertThat(entry.lastModified()).isEqualTo("2026-08-10");
		});
	}

	@Test
	void parsesSitemapIndex() {
		var parsed = parse("""
				<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
				  <sitemap><loc>https://example.com/pages.xml</loc></sitemap>
				</sitemapindex>
				""");

		assertThat(parsed.kind()).isEqualTo(SitemapDocumentKind.INDEX);
		assertThat(parsed.entries()).singleElement().satisfies(entry -> {
			assertThat(entry.type()).isEqualTo(SitemapEntryType.SITEMAP);
			assertThat(entry.location()).isEqualTo("https://example.com/pages.xml");
		});
	}

	@Test
	void decompressesGzipWithinTheUncompressedLimit() throws Exception {
		byte[] compressed = gzip("""
				<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
				  <url><loc>https://example.com/compressed</loc></url>
				</urlset>
				""");

		var parsed = parser.parse(compressed);

		assertThat(parsed.compressed()).isTrue();
		assertThat(parsed.uncompressedBytes()).isGreaterThan(compressed.length);
		assertThat(parsed.entries()).extracting(SitemapParser.ParsedEntry::location)
			.containsExactly("https://example.com/compressed");
	}

	@Test
	void rejectsDoctypeAndEntityExpansion() {
		byte[] xml = """
				<?xml version="1.0"?>
				<!DOCTYPE urlset [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
				<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
				  <url><loc>&xxe;</loc></url>
				</urlset>
				""".getBytes(StandardCharsets.UTF_8);

		assertThatThrownBy(() -> parser.parse(xml))
			.isInstanceOf(SitemapParseException.class);
	}

	@Test
	void rejectsMissingProtocolNamespace() {
		assertThatThrownBy(() -> parse("""
				<urlset><url><loc>https://example.com/</loc></url></urlset>
				"""))
			.isInstanceOfSatisfying(
					SitemapParseException.class,
					error -> assertThat(error.errorCode()).isEqualTo("SITEMAP_NAMESPACE_INVALID"));
	}

	@Test
	void rejectsEntriesWithoutLocation() {
		assertThatThrownBy(() -> parse("""
				<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
				  <url><lastmod>2026-08-10</lastmod></url>
				</urlset>
				"""))
			.isInstanceOfSatisfying(
					SitemapParseException.class,
					error -> assertThat(error.errorCode()).isEqualTo("SITEMAP_LOCATION_MISSING"));
	}

	private SitemapParser.ParsedSitemap parse(String value) {
		return parser.parse(value.getBytes(StandardCharsets.UTF_8));
	}

	private static byte[] gzip(String value) throws Exception {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
			gzip.write(value.getBytes(StandardCharsets.UTF_8));
		}
		return output.toByteArray();
	}
}
