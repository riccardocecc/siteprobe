package dev.siteprobe.api.observations.dom;

import java.util.Objects;

public record DomNodeEvidence(String selector, String excerpt) {

	public DomNodeEvidence {
		Objects.requireNonNull(selector, "selector must not be null");
		Objects.requireNonNull(excerpt, "excerpt must not be null");
	}
}
