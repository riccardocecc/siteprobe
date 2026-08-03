package dev.siteprobe.api.scan.domain;

import java.util.Objects;
import java.util.UUID;

public record ScanId(UUID value) {

	public ScanId {
		Objects.requireNonNull(value, "value must not be null");
	}

	public static ScanId create() {
		return new ScanId(UUID.randomUUID());
	}

	public static ScanId parse(String value) {
		return new ScanId(UUID.fromString(value));
	}

	@Override
	public String toString() {
		return value.toString();
	}
}
