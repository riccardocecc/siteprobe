package dev.siteprobe.api.crawl;

import java.util.Locale;

import dev.siteprobe.api.observations.http.HttpExchangeObservation;

final class CrawlContentTypes {

	private CrawlContentTypes() {
	}

	static boolean isHtml(HttpExchangeObservation observation) {
		return mediaType(observation)
			.map(value -> value.equals("text/html") || value.equals("application/xhtml+xml"))
			.orElse(false);
	}

	static java.util.Optional<String> mediaType(HttpExchangeObservation observation) {
		return observation.headers().stream()
			.filter(header -> header.name().equalsIgnoreCase("Content-Type"))
			.map(header -> header.value().split(";", 2)[0].strip().toLowerCase(Locale.ROOT))
			.filter(value -> !value.isEmpty())
			.findFirst();
	}
}
