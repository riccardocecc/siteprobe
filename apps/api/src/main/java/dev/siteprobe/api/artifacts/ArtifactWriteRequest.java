package dev.siteprobe.api.artifacts;

import java.time.Instant;
import java.util.Objects;

import dev.siteprobe.api.scan.domain.ScanId;

public record ArtifactWriteRequest(
		ScanId scanId,
		String objectKey,
		String mediaType,
		long expectedSizeBytes,
		ArtifactReference.Visibility visibility,
		Instant retentionUntil) {

	public ArtifactWriteRequest {
		Objects.requireNonNull(scanId, "scanId must not be null");
		Objects.requireNonNull(objectKey, "objectKey must not be null");
		Objects.requireNonNull(mediaType, "mediaType must not be null");
		Objects.requireNonNull(visibility, "visibility must not be null");
		Objects.requireNonNull(retentionUntil, "retentionUntil must not be null");
		if (expectedSizeBytes < 0) {
			throw new IllegalArgumentException("expectedSizeBytes must not be negative");
		}
	}
}
