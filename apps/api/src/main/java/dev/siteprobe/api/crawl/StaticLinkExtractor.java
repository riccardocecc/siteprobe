package dev.siteprobe.api.crawl;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import dev.siteprobe.api.observations.http.HttpExchangeObservation;

@Component
final class StaticLinkExtractor {

	private static final int MAX_LINKS_PER_PAGE = 2_000;
	private static final int MAX_REL_LENGTH = 512;

	List<DiscoveredLink> extract(HttpExchangeObservation observation) {
		if (!isHtml(observation)) {
			return List.of();
		}

		Document document;
		try {
			document = Jsoup.parse(
					new ByteArrayInputStream(observation.body()),
					null,
					observation.url().toString());
		}
		catch (IOException exception) {
			throw new IllegalArgumentException("The captured HTML links could not be parsed.", exception);
		}

		List<Element> anchors = document.select("a[href]").stream()
			.limit(MAX_LINKS_PER_PAGE)
			.toList();
		return java.util.stream.IntStream.range(0, anchors.size())
			.mapToObj(index -> link(anchors.get(index), index))
			.filter(java.util.Objects::nonNull)
			.toList();
	}

	private static DiscoveredLink link(Element anchor, int position) {
		String rawHref = anchor.attr("href").trim();
		if (rawHref.isEmpty()) {
			return null;
		}
		String target = anchor.absUrl("href");
		if (target.isBlank()) {
			target = rawHref;
		}
		String rel = truncate(anchor.attr("rel").trim().toLowerCase(Locale.ROOT), MAX_REL_LENGTH);
		java.util.Set<String> relTokens = java.util.Arrays.stream(rel.split("\\s+"))
			.filter(token -> !token.isBlank())
			.collect(java.util.stream.Collectors.toSet());
		return new DiscoveredLink(
				target,
				rel,
				sha256(anchor.text().strip()),
				position,
				!relTokens.contains("nofollow"));
	}

	private static boolean isHtml(HttpExchangeObservation observation) {
		return observation.headers().stream()
			.filter(header -> header.name().equalsIgnoreCase("Content-Type"))
			.map(header -> header.value().toLowerCase(Locale.ROOT))
			.anyMatch(value -> value.contains("text/html") || value.contains("application/xhtml+xml"));
	}

	private static String sha256(String value) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
				.digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available.", exception);
		}
	}

	private static String truncate(String value, int maxLength) {
		return value.length() <= maxLength ? value : value.substring(0, maxLength);
	}
}
