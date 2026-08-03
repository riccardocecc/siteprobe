package dev.siteprobe.api.httpfetch;

import java.util.Objects;

public record TransportHeader(String name, String value) {

	public TransportHeader {
		Objects.requireNonNull(name, "name must not be null");
		Objects.requireNonNull(value, "value must not be null");
	}
}
