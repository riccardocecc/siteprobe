package dev.siteprobe.api.httpfetch;

import java.util.Locale;
import java.util.Set;

import dev.siteprobe.api.observations.http.ObservedHttpHeader;

final class HttpHeaderRedactor {

	private static final Set<String> FULLY_REDACTED = Set.of(
			"authorization",
			"proxy-authorization",
			"authentication-info",
			"proxy-authentication-info",
			"x-api-key");

	private HttpHeaderRedactor() {
	}

	static ObservedHttpHeader redact(TransportHeader header) {
		String normalizedName = header.name().toLowerCase(Locale.ROOT);
		if (FULLY_REDACTED.contains(normalizedName)) {
			return new ObservedHttpHeader(header.name(), "<redacted>", true);
		}
		if ("set-cookie".equals(normalizedName)) {
			return new ObservedHttpHeader(
					header.name(),
					redactSetCookie(header.value()),
					true);
		}
		if ("location".equals(normalizedName)) {
			String redacted = redactLocation(header.value());
			return new ObservedHttpHeader(
					header.name(),
					redacted,
					!redacted.equals(header.value()));
		}
		return new ObservedHttpHeader(header.name(), header.value(), false);
	}

	private static String redactSetCookie(String value) {
		int equals = value.indexOf('=');
		if (equals < 0) {
			return "<redacted>";
		}
		int attributes = value.indexOf(';', equals + 1);
		String suffix = attributes < 0 ? "" : value.substring(attributes);
		return value.substring(0, equals + 1) + "<redacted>" + suffix;
	}

	private static String redactLocation(String value) {
		String sanitized = redactUserInfo(value);
		int fragmentStart = sanitized.indexOf('#');
		if (fragmentStart >= 0) {
			sanitized = sanitized.substring(0, fragmentStart);
		}
		int queryStart = sanitized.indexOf('?');
		if (queryStart < 0) {
			return sanitized;
		}
		String query = sanitized.substring(queryStart + 1);
		String redactedQuery = query.isEmpty()
				? ""
				: String.join("&", java.util.Arrays.stream(query.split("&", -1))
						.map(HttpHeaderRedactor::redactQueryPair)
						.toList());
		return sanitized.substring(0, queryStart + 1) + redactedQuery;
	}

	private static String redactUserInfo(String value) {
		int authorityStart;
		int schemeSeparator = value.indexOf("://");
		if (schemeSeparator >= 0) {
			authorityStart = schemeSeparator + 3;
		}
		else if (value.startsWith("//")) {
			authorityStart = 2;
		}
		else {
			return value;
		}

		int authorityEnd = value.length();
		for (char delimiter : new char[] {'/', '?', '#'}) {
			int candidate = value.indexOf(delimiter, authorityStart);
			if (candidate >= 0) {
				authorityEnd = Math.min(authorityEnd, candidate);
			}
		}
		int at = value.lastIndexOf('@', authorityEnd - 1);
		if (at < authorityStart) {
			return value;
		}
		return value.substring(0, authorityStart)
				+ "<redacted>@"
				+ value.substring(at + 1);
	}

	private static String redactQueryPair(String pair) {
		int equals = pair.indexOf('=');
		return equals < 0
				? "<redacted>"
				: pair.substring(0, equals + 1) + "<redacted>";
	}
}
