package dev.siteprobe.api.evidence.persistence;

import java.util.List;
import java.util.UUID;

import dev.siteprobe.api.artifacts.ArtifactId;

public record PersistedFetchEvidence(
		List<UUID> httpObservationIds,
		List<UUID> tlsObservationIds,
		List<ArtifactId> artifactIds) {

	public PersistedFetchEvidence {
		httpObservationIds = List.copyOf(httpObservationIds);
		tlsObservationIds = List.copyOf(tlsObservationIds);
		artifactIds = List.copyOf(artifactIds);
	}
}
