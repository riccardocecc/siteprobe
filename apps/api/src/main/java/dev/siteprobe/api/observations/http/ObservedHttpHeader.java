package dev.siteprobe.api.observations.http;

import java.util.Objects;

public record ObservedHttpHeader(String name, String value, boolean redacted) {

	public ObservedHttpHeader {
		Objects.requireNonNull(name, "name must not be null");
		Objects.requireNonNull(value, "value must not be null");
	}
}
