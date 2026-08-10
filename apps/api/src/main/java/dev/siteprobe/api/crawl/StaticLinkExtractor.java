package dev.siteprobe.api.crawl;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

import java.net.URI;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import dev.siteprobe.api.observations.http.HttpExchangeObservation;

@Component
final class StaticLinkExtractor {

	private static final int MAX_LINKS_PER_PAGE = 2_000;
	private static final int MAX_REL_LENGTH = 512;
	private static final Pattern LINK_VALUE = Pattern.compile(
			"<([^>]+)>\\s*(?:;\\s*rel\\s*=\\s*\\\"?([^\\\";,]+)\\\"?)?",
			Pattern.CASE_INSENSITIVE);

	List<DiscoveredLink> extract(HttpExchangeObservation observation) {
		if (!CrawlContentTypes.isHtml(observation)) {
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

		List<DiscoveredLink> links = new ArrayList<>();
		observation.headers().stream()
			.filter(header -> header.name().equalsIgnoreCase("Link"))
			.forEach(header -> headerLinks(header.value(), observation.url(), links));
		for (Element canonical : document.select("link[rel~=canonical][href]")) {
			if (links.size() >= MAX_LINKS_PER_PAGE) {
				break;
			}
			String target = canonical.absUrl("href");
			if (!target.isBlank()) {
				links.add(discovered(
						target, "canonical", "", links.size(), true,
						DiscoveredLink.LinkKind.CANONICAL, false, 20));
			}
		}
		for (Element anchor : document.select("a[href]")) {
			if (links.size() >= MAX_LINKS_PER_PAGE) {
				break;
			}
			DiscoveredLink link = link(anchor, links.size());
			if (link != null) {
				links.add(link);
			}
		}
		return List.copyOf(links);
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
		boolean primaryNavigation = anchor.parents().stream().anyMatch(parent ->
				parent.tagName().equalsIgnoreCase("nav")
						|| parent.attr("role").equalsIgnoreCase("navigation"));
		return discovered(
				target,
				rel,
				anchor.text().strip(),
				position,
				!relTokens.contains("nofollow"),
				DiscoveredLink.LinkKind.ANCHOR,
				primaryNavigation,
				primaryNavigation ? 30 : 40);
	}

	private static void headerLinks(String value, URI base, List<DiscoveredLink> links) {
		Matcher matcher = LINK_VALUE.matcher(value);
		while (matcher.find() && links.size() < MAX_LINKS_PER_PAGE) {
			String relation = matcher.group(2) == null ? "" : matcher.group(2).strip().toLowerCase(Locale.ROOT);
			String target;
			try {
				target = base.resolve(matcher.group(1).strip()).toString();
			}
			catch (IllegalArgumentException exception) {
				continue;
			}
			links.add(discovered(
					target, relation, "", links.size(), !relation.contains("nofollow"),
					DiscoveredLink.LinkKind.HTTP_HEADER, false, 20));
		}
	}

	private static DiscoveredLink discovered(
			String target,
			String rel,
			String anchorText,
			int position,
			boolean followable,
			DiscoveredLink.LinkKind kind,
			boolean primaryNavigation,
			int priority) {
		return new DiscoveredLink(
				target,
				truncate(rel, MAX_REL_LENGTH),
				sha256(anchorText),
				position,
				followable,
				kind,
				primaryNavigation,
				fragmentHash(target),
				priority);
	}

	private static String fragmentHash(String target) {
		try {
			String fragment = URI.create(target).getRawFragment();
			return fragment == null || fragment.isBlank() ? null : sha256(fragment);
		}
		catch (IllegalArgumentException exception) {
			return null;
		}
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
