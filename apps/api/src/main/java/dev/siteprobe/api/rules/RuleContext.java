package dev.siteprobe.api.rules;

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
		return new RuleContext(fetch, fetch.finalObservation(), dom, Set.of(
				"http.status", "http.headers", "http.body", "http.redirect-chain",
				"dom.document", "dom.headings", "dom.images", "dom.scripts",
				"dom.resources", "dom.metadata", "dom.viewport"));
	}

	public String header(String name) {
		return http.headers().stream()
			.filter(header -> header.name().equalsIgnoreCase(name))
			.map(header -> header.value().strip())
			.filter(value -> !value.isEmpty())
			.findFirst().orElse(null);
	}
}
