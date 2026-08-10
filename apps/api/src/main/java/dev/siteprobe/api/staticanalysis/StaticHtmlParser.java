package dev.siteprobe.api.staticanalysis;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.List;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import dev.siteprobe.api.observations.dom.DomNodeEvidence;
import dev.siteprobe.api.observations.dom.StaticDomObservation;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;

@Component
public class StaticHtmlParser {

	private static final int SELECTOR_LIMIT = 240;
	private static final int EXCERPT_LIMIT = 500;

	public StaticDomObservation parse(HttpExchangeObservation http) {
		Document document;
		try {
			document = Jsoup.parse(
					new ByteArrayInputStream(http.body()),
					null,
					http.url().toString());
		}
		catch (IOException exception) {
			throw new IllegalArgumentException("The captured HTML could not be parsed.", exception);
		}

		Element html = document.selectFirst("html");
		Element title = document.selectFirst("head > title");
		Element body = document.body();
		Element metaCsp = document.select("head meta[http-equiv]").stream()
			.filter(element -> element.attr("http-equiv").equalsIgnoreCase("Content-Security-Policy"))
			.findFirst().orElse(null);
		String language = html == null ? null : normalized(html.attr("lang"));
		List<String> canonicals = document.select("link[rel~=canonical]").stream()
			.map(element -> normalized(element.attr("href")))
			.filter(java.util.Objects::nonNull)
			.toList();

		return new StaticDomObservation(
				UUID.randomUUID(),
				http.scanId(),
				http.observationId(),
				http.url(),
				http.observedAt(),
				http.bodySha256(),
				normalized(document.title()),
				language,
				document.getAllElements().size(),
				document.select("h1,h2,h3,h4,h5,h6").size(),
				document.select("h1").size(),
				document.select("a[href]").size(),
				document.select("img").size(),
				document.select("form").size(),
				document.select("script").size(),
				document.select("meta[name=description]").stream()
					.findFirst()
					.map(element -> normalized(element.attr("content")))
					.orElse(null),
				canonicals,
				document.select("h1").stream().findFirst()
					.map(Element::text).map(String::strip).filter(value -> !value.isBlank())
					.map(StaticHtmlParser::sha256).orElse(null),
				simHash(body == null ? "" : body.text()),
				document.select("[id], a[name]").stream()
					.map(element -> element.hasAttr("id") ? element.attr("id") : element.attr("name"))
					.map(String::strip).filter(value -> !value.isBlank())
					.limit(5_000).map(StaticHtmlParser::sha256).distinct().toList(),
				document.select("meta[name=robots]").stream()
					.findFirst().map(element -> normalized(element.attr("content"))).orElse(null),
				document.select("meta[name=viewport]").stream()
					.findFirst().map(element -> normalized(element.attr("content"))).orElse(null),
				metaCsp == null ? null : normalized(metaCsp.attr("content")),
				evidence(metaCsp, "head > meta[http-equiv=Content-Security-Policy]"),
				evidence(document.select("h1")),
				evidence(document.select("img:not([alt])")),
				evidence(document.select("img:not([width]), img:not([height])")),
				evidence(document.select("head script[src]:not([async]):not([defer]):not([type=module])")),
				evidence(document.select("[src^=http://], link[href^=http://], form[action^=http://]")),
				evidence(html, "html"),
				evidence(title, "head > title"),
				evidence(body, "body"));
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

	private static String simHash(String value) {
		int[] weights = new int[64];
		for (String token : value.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
			if (token.isBlank()) {
				continue;
			}
			long hash = Long.parseUnsignedLong(sha256(token).substring(0, 16), 16);
			for (int bit = 0; bit < 64; bit++) {
				weights[bit] += (hash & 1L << bit) == 0 ? -1 : 1;
			}
		}
		long fingerprint = 0;
		for (int bit = 0; bit < 64; bit++) {
			if (weights[bit] >= 0) {
				fingerprint |= 1L << bit;
			}
		}
		return String.format(Locale.ROOT, "%016x", fingerprint);
	}

	private static List<DomNodeEvidence> evidence(org.jsoup.select.Elements elements) {
		return elements.stream().limit(20)
			.map(element -> evidence(element, element.tagName()))
			.toList();
	}

	private static DomNodeEvidence evidence(Element element, String fallbackSelector) {
		if (element == null) {
			return new DomNodeEvidence(fallbackSelector, "Node not present");
		}
		String selector = truncate(element.cssSelector(), SELECTOR_LIMIT);
		Element safe = element.clone();
		safe.getAllElements().forEach(StaticHtmlParser::redact);
		return new DomNodeEvidence(selector, truncate(safe.outerHtml(), EXCERPT_LIMIT));
	}

	private static void redact(Element element) {
		element.textNodes().forEach(node -> node.text("[redacted]"));
		element.attributes().asList().stream()
			.map(attribute -> attribute.getKey())
			.filter(key -> key.equalsIgnoreCase("value")
					|| key.equalsIgnoreCase("srcdoc")
					|| key.toLowerCase(Locale.ROOT).startsWith("on"))
			.toList()
			.forEach(element::removeAttr);
		for (String attribute : new String[] {"href", "src", "action"}) {
			if (element.hasAttr(attribute)) {
				element.attr(attribute, redactUrl(element.attr(attribute)));
			}
		}
	}

	private static String redactUrl(String value) {
		try {
			URI uri = URI.create(value);
			if (uri.getRawQuery() == null && uri.getRawFragment() == null) {
				return value;
			}
			return new URI(uri.getScheme(), uri.getRawAuthority(), uri.getRawPath(), null, null).toString();
		}
		catch (Exception ignored) {
			return "[redacted-url]";
		}
	}

	private static String normalized(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		return value.strip();
	}

	private static String truncate(String value, int length) {
		return value.length() <= length ? value : value.substring(0, length);
	}
}
