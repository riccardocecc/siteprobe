package dev.siteprobe.api.artifacts;

import java.time.Instant;
import java.util.Objects;

import dev.siteprobe.api.scan.domain.ScanId;

public record ArtifactReference(
		ArtifactId artifactId,
		ScanId scanId,
		String objectKey,
		String mediaType,
		String checksumSha256,
		long sizeBytes,
		Visibility visibility,
		Instant retentionUntil) {

	public ArtifactReference {
		Objects.requireNonNull(artifactId, "artifactId must not be null");
		Objects.requireNonNull(scanId, "scanId must not be null");
		Objects.requireNonNull(objectKey, "objectKey must not be null");
		Objects.requireNonNull(mediaType, "mediaType must not be null");
		Objects.requireNonNull(checksumSha256, "checksumSha256 must not be null");
		Objects.requireNonNull(visibility, "visibility must not be null");
		Objects.requireNonNull(retentionUntil, "retentionUntil must not be null");
		if (sizeBytes < 0) {
			throw new IllegalArgumentException("sizeBytes must not be negative");
		}
	}

	public enum Visibility {
		PRIVATE,
		SHAREABLE
	}
}
