package dev.siteprobe.api.artifacts;

import java.util.Objects;
import java.util.UUID;

public record ArtifactId(UUID value) {

	public ArtifactId {
		Objects.requireNonNull(value, "value must not be null");
	}

	public static ArtifactId create() {
		return new ArtifactId(UUID.randomUUID());
	}
}
