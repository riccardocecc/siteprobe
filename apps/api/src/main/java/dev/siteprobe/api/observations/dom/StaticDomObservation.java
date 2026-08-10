package dev.siteprobe.api.observations.dom;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.List;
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
		List<String> canonicalUrls,
		String h1TextSha256,
		String contentSimHash,
		List<String> fragmentHashes,
			String metaRobots,
			String viewport,
			String metaCsp,
			DomNodeEvidence metaCspEvidence,
			List<DomNodeEvidence> h1Evidence,
		List<DomNodeEvidence> imagesMissingAlt,
		List<DomNodeEvidence> imagesMissingDimensions,
		List<DomNodeEvidence> blockingHeadScripts,
		List<DomNodeEvidence> mixedContent,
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
		canonicalUrls = List.copyOf(canonicalUrls);
		fragmentHashes = List.copyOf(fragmentHashes);
		h1Evidence = List.copyOf(h1Evidence);
		imagesMissingAlt = List.copyOf(imagesMissingAlt);
		imagesMissingDimensions = List.copyOf(imagesMissingDimensions);
		blockingHeadScripts = List.copyOf(blockingHeadScripts);
		mixedContent = List.copyOf(mixedContent);
		Objects.requireNonNull(metaCspEvidence, "metaCspEvidence must not be null");
		Objects.requireNonNull(htmlEvidence, "htmlEvidence must not be null");
		Objects.requireNonNull(titleEvidence, "titleEvidence must not be null");
		Objects.requireNonNull(bodyEvidence, "bodyEvidence must not be null");
	}

	@Override
	public ObservationType type() {
		return ObservationType.STATIC_DOM;
	}
}
