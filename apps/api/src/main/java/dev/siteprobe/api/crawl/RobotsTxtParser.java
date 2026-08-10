package dev.siteprobe.api.crawl;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Component;

@Component
final class RobotsTxtParser {

	private static final String SITEPROBE_AGENT = "siteprobebot";

	ParsedRobots parse(byte[] body) {
		String text;
		boolean valid = true;
		try {
			text = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT)
				.decode(ByteBuffer.wrap(body))
				.toString();
		}
		catch (CharacterCodingException exception) {
			text = new String(body, StandardCharsets.UTF_8);
			valid = false;
		}
		if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
			text = text.substring(1);
		}

		List<Group> groups = new ArrayList<>();
		List<String> sitemapUrls = new ArrayList<>();
		Group current = null;
		boolean currentHasRules = false;
		for (String rawLine : text.split("\\R", -1)) {
			String line = stripComment(rawLine).strip();
			if (line.isEmpty()) {
				continue;
			}
			int separator = line.indexOf(':');
			if (separator < 0) {
				continue;
			}
			String field = line.substring(0, separator).strip().toLowerCase(Locale.ROOT);
			String value = line.substring(separator + 1).strip();
			switch (field) {
				case "user-agent" -> {
					if (current == null || currentHasRules) {
						current = new Group();
						groups.add(current);
						currentHasRules = false;
					}
					if (!value.isEmpty()) {
						current.agents.add(value.toLowerCase(Locale.ROOT));
					}
				}
				case "allow", "disallow" -> {
					if (current != null && !current.agents.isEmpty()) {
						current.rules.add(new Rule(field.equals("allow"), value));
						currentHasRules = true;
					}
				}
				case "sitemap" -> {
					if (!value.isEmpty()) {
						sitemapUrls.add(value);
					}
				}
				default -> {
					// Unknown records are ignored as required by the robots protocol.
				}
			}
		}

		List<Group> selected = groups.stream()
			.filter(group -> group.matches(SITEPROBE_AGENT))
			.toList();
		String appliedAgent = "SiteProbeBot";
		if (selected.isEmpty()) {
			selected = groups.stream().filter(group -> group.matches("*")).toList();
			appliedAgent = selected.isEmpty() ? null : "*";
		}
		List<Rule> rules = selected.stream().flatMap(group -> group.rules.stream()).toList();
		return new ParsedRobots(valid, appliedAgent, rules, sitemapUrls);
	}

	private static String stripComment(String value) {
		int comment = value.indexOf('#');
		return comment < 0 ? value : value.substring(0, comment);
	}

	static final class ParsedRobots {

		private final boolean valid;
		private final String appliedUserAgent;
		private final List<Rule> rules;
		private final List<String> sitemapUrls;

		private ParsedRobots(
				boolean valid,
				String appliedUserAgent,
				List<Rule> rules,
				List<String> sitemapUrls) {
			this.valid = valid;
			this.appliedUserAgent = appliedUserAgent;
			this.rules = List.copyOf(rules);
			this.sitemapUrls = List.copyOf(sitemapUrls);
		}

		RobotsDecision decide(UUID observationId, URI target) {
			String path = target.getRawPath();
			if (path == null || path.isEmpty()) {
				path = "/";
			}
			if (target.getRawQuery() != null) {
				path += "?" + target.getRawQuery();
			}
			path = normalizeOctets(path);
			Rule selected = null;
			for (Rule rule : rules) {
				if (!rule.matches(path)) {
					continue;
				}
				if (selected == null
						|| rule.specificity > selected.specificity
						|| rule.specificity == selected.specificity && rule.allow && !selected.allow) {
					selected = rule;
				}
			}
			return new RobotsDecision(
					observationId,
					selected == null || selected.allow,
					appliedUserAgent,
					selected == null ? null : selected.directive());
		}

		boolean valid() {
			return valid;
		}

		String appliedUserAgent() {
			return appliedUserAgent;
		}

		List<String> sitemapUrls() {
			return sitemapUrls;
		}
	}

	private static final class Group {
		private final List<String> agents = new ArrayList<>();
		private final List<Rule> rules = new ArrayList<>();

		private boolean matches(String productToken) {
			return agents.stream().anyMatch(agent -> agent.equalsIgnoreCase(productToken));
		}
	}

	private static final class Rule {
		private final boolean allow;
		private final String value;
		private final int specificity;
		private final String pattern;
		private final boolean endAnchored;

		private Rule(boolean allow, String value) {
			this.allow = allow;
			this.value = normalizeOctets(value);
			this.specificity = octetSpecificity(this.value);
			this.endAnchored = this.value.endsWith("$");
			this.pattern = endAnchored ? this.value.substring(0, this.value.length() - 1) : this.value;
		}

		private boolean matches(String path) {
			if (value.isEmpty()) {
				return false;
			}
			int patternIndex = 0;
			int pathIndex = 0;
			int wildcardIndex = -1;
			int wildcardPathIndex = -1;
			while (pathIndex < path.length()) {
				if (patternIndex == pattern.length()) {
					return !endAnchored;
				}
				char patternCharacter = pattern.charAt(patternIndex);
				if (patternCharacter == '*') {
					wildcardIndex = patternIndex++;
					wildcardPathIndex = pathIndex;
				}
				else if (patternCharacter == path.charAt(pathIndex)) {
					patternIndex++;
					pathIndex++;
				}
				else if (wildcardIndex >= 0) {
					patternIndex = wildcardIndex + 1;
					pathIndex = ++wildcardPathIndex;
				}
				else {
					return false;
				}
			}
			while (patternIndex < pattern.length() && pattern.charAt(patternIndex) == '*') {
				patternIndex++;
			}
			return patternIndex == pattern.length();
		}

		private String directive() {
			return (allow ? "Allow: " : "Disallow: ") + value;
		}

	}

	private static int octetSpecificity(String value) {
		int specificity = 0;
		for (int index = 0; index < value.length();) {
			char character = value.charAt(index);
			if (character == '*' || character == '$') {
				index++;
				continue;
			}
			if (character == '%' && index + 2 < value.length()
					&& isHex(value.charAt(index + 1)) && isHex(value.charAt(index + 2))) {
				index += 3;
			}
			else {
				index++;
			}
			specificity++;
		}
		return specificity;
	}

	private static String normalizeOctets(String value) {
		StringBuilder normalized = new StringBuilder();
		for (int index = 0; index < value.length();) {
			char character = value.charAt(index);
			if (character == '%' && index + 2 < value.length()
					&& isHex(value.charAt(index + 1)) && isHex(value.charAt(index + 2))) {
				int octet = Integer.parseInt(value.substring(index + 1, index + 3), 16);
				if (isUnreserved(octet)) {
					normalized.append((char) octet);
				}
				else {
					normalized.append('%')
						.append(Character.toUpperCase(value.charAt(index + 1)))
						.append(Character.toUpperCase(value.charAt(index + 2)));
				}
				index += 3;
				continue;
			}
			int codePoint = value.codePointAt(index);
			if (codePoint <= 0x7f) {
				normalized.append((char) codePoint);
			}
			else {
				byte[] encoded = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8);
				for (byte octet : encoded) {
					normalized.append('%').append(String.format(Locale.ROOT, "%02X", octet & 0xff));
				}
			}
			index += Character.charCount(codePoint);
		}
		return normalized.toString();
	}

	private static boolean isHex(char value) {
		return value >= '0' && value <= '9'
				|| value >= 'a' && value <= 'f'
				|| value >= 'A' && value <= 'F';
	}

	private static boolean isUnreserved(int value) {
		return value >= 'a' && value <= 'z'
				|| value >= 'A' && value <= 'Z'
				|| value >= '0' && value <= '9'
				|| value == '-' || value == '.' || value == '_' || value == '~';
	}
}
