package dev.siteprobe.api.rules;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.observations.dom.StaticDomObservation;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;

public record RuleContext(
		SecureFetchResult fetch,
		HttpExchangeObservation http,
		StaticDomObservation dom,
		Set<String> availableFacts) {

	public RuleContext {
		availableFacts = Set.copyOf(availableFacts);
	}

	public static RuleContext of(SecureFetchResult fetch, StaticDomObservation dom) {
		HttpExchangeObservation http = fetch.finalObservation();
		Set<String> facts = new LinkedHashSet<>(Set.of(
				"http.status", "http.headers", "http.body", "http.redirect-chain"));
		if (isHtml(http)) {
			facts.addAll(Set.of(
					"dom.document", "dom.headings", "dom.images", "dom.scripts",
					"dom.resources", "dom.metadata", "dom.viewport"));
		}
		return new RuleContext(fetch, http, dom, facts);
	}

	private static boolean isHtml(HttpExchangeObservation http) {
		return http.headers().stream()
			.filter(header -> header.name().equalsIgnoreCase("Content-Type"))
			.map(header -> header.value().split(";", 2)[0].strip().toLowerCase(Locale.ROOT))
			.anyMatch(value -> value.equals("text/html") || value.equals("application/xhtml+xml"));
	}

	public String header(String name) {
		return http.headers().stream()
			.filter(header -> header.name().equalsIgnoreCase(name))
			.map(header -> header.value().strip())
			.filter(value -> !value.isEmpty())
			.findFirst().orElse(null);
	}
}
