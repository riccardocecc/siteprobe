package dev.siteprobe.api.crawl;

import java.util.UUID;

public record RobotsDecision(
		UUID observationId,
		boolean allowed,
		String matchedUserAgent,
		String matchedDirective) {

	static RobotsDecision disabled() {
		return new RobotsDecision(null, true, null, null);
	}
}
