package dev.siteprobe.api.observations.dom;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import dev.siteprobe.api.observations.Observation;
import dev.siteprobe.api.observations.ObservationType;
import dev.siteprobe.api.scan.domain.ScanId;

public record StaticDomObservation(
		UUID observationId,
		ScanId scanId,
		UUID httpObservationId,
		URI url,
		Instant observedAt,
		String documentSha256,
		String title,
		String language,
		int elementCount,
		int headingCount,
		int h1Count,
		int linkCount,
		int imageCount,
		int formCount,
		int scriptCount,
		String metaDescription,
		String canonicalUrl,
		DomNodeEvidence htmlEvidence,
		DomNodeEvidence titleEvidence,
		DomNodeEvidence bodyEvidence) implements Observation {

	public StaticDomObservation {
		Objects.requireNonNull(observationId, "observationId must not be null");
		Objects.requireNonNull(scanId, "scanId must not be null");
		Objects.requireNonNull(httpObservationId, "httpObservationId must not be null");
		Objects.requireNonNull(url, "url must not be null");
		Objects.requireNonNull(observedAt, "observedAt must not be null");
		Objects.requireNonNull(documentSha256, "documentSha256 must not be null");
		Objects.requireNonNull(htmlEvidence, "htmlEvidence must not be null");
		Objects.requireNonNull(titleEvidence, "titleEvidence must not be null");
		Objects.requireNonNull(bodyEvidence, "bodyEvidence must not be null");
	}

	@Override
	public ObservationType type() {
		return ObservationType.STATIC_DOM;
	}
}
