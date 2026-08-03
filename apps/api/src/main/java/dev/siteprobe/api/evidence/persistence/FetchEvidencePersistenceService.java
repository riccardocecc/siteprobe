package dev.siteprobe.api.evidence.persistence;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.siteprobe.api.artifacts.ArtifactId;
import dev.siteprobe.api.artifacts.ArtifactReference;
import dev.siteprobe.api.artifacts.ArtifactStore;
import dev.siteprobe.api.artifacts.ArtifactWriteRequest;
import dev.siteprobe.api.configuration.EvidencePersistenceProperties;
import dev.siteprobe.api.configuration.SiteProbeProperties;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.observations.tls.TlsObservation;
import dev.siteprobe.api.scan.domain.ScanId;

@Service
public class FetchEvidencePersistenceService {

	private static final String DEFAULT_MEDIA_TYPE = "application/octet-stream";
	private static final int MEDIA_TYPE_MAX_LENGTH = 160;

	private final HttpObservationJpaRepository httpRepository;
	private final TlsObservationJpaRepository tlsRepository;
	private final ArtifactStore artifactStore;
	private final long inlineBodyMaxBytes;
	private final int artifactRetentionDays;
	private final Clock clock;

	@Autowired
	public FetchEvidencePersistenceService(
			HttpObservationJpaRepository httpRepository,
			TlsObservationJpaRepository tlsRepository,
			ArtifactStore artifactStore,
			EvidencePersistenceProperties evidenceProperties,
			SiteProbeProperties siteProbeProperties) {
		this(
				httpRepository,
				tlsRepository,
				artifactStore,
				evidenceProperties.inlineBodyMaxBytes(),
				siteProbeProperties.retention().artifactDays(),
				Clock.systemUTC());
	}

	FetchEvidencePersistenceService(
			HttpObservationJpaRepository httpRepository,
			TlsObservationJpaRepository tlsRepository,
			ArtifactStore artifactStore,
			long inlineBodyMaxBytes,
			int artifactRetentionDays,
			Clock clock) {
		this.httpRepository = httpRepository;
		this.tlsRepository = tlsRepository;
		this.artifactStore = artifactStore;
		this.inlineBodyMaxBytes = inlineBodyMaxBytes;
		this.artifactRetentionDays = artifactRetentionDays;
		this.clock = clock;
	}

	@Transactional
	public PersistedFetchEvidence persist(SecureFetchResult result) {
		if (result == null) {
			throw invalid("Fetch evidence must not be null.");
		}
		return persist(result.observations(), result.tlsObservations());
	}

	@Transactional
	public PersistedFetchEvidence persistPartial(
			List<HttpExchangeObservation> httpObservations,
			List<TlsObservation> tlsObservations) {
		return persist(httpObservations, tlsObservations);
	}

	private PersistedFetchEvidence persist(
			List<HttpExchangeObservation> httpObservations,
			List<TlsObservation> tlsObservations) {
		ValidatedEvidence validated = validate(httpObservations, tlsObservations);
		List<UUID> httpIds = new ArrayList<>();
		List<UUID> tlsIds = new ArrayList<>();
		List<ArtifactId> artifactIds = new ArrayList<>();
		Map<Integer, UUID> httpIdByHop = new HashMap<>();

		for (HttpExchangeObservation observation : validated.httpObservations()) {
			BodyPlacement bodyPlacement = placeBody(observation);
			httpRepository.save(HttpObservationEntity.from(
					observation,
					bodyPlacement.inlineBody(),
					bodyPlacement.artifactId()));
			httpIds.add(observation.observationId());
			httpIdByHop.put(observation.hopIndex(), observation.observationId());
			if (bodyPlacement.artifactId() != null) {
				artifactIds.add(bodyPlacement.artifactId());
			}
		}

		for (TlsObservation observation : validated.tlsObservations()) {
			UUID httpObservationId = httpIdByHop.get(observation.hopIndex());
			tlsRepository.save(TlsObservationEntity.from(observation, httpObservationId));
			tlsIds.add(observation.observationId());
		}

		httpRepository.flush();
		tlsRepository.flush();
		return new PersistedFetchEvidence(httpIds, tlsIds, artifactIds);
	}

	private ValidatedEvidence validate(
			List<HttpExchangeObservation> httpObservations,
			List<TlsObservation> tlsObservations) {
		if (httpObservations == null || httpObservations.isEmpty()) {
			throw invalid("Fetch evidence must contain at least one HTTP observation.");
		}
		if (tlsObservations == null) {
			throw invalid("TLS observations must not be null.");
		}
		ScanId scanId = httpObservations.getFirst().scanId();
		Map<Integer, HttpExchangeObservation> httpByHop = new HashMap<>();
		Set<UUID> observationIds = new HashSet<>();
		for (HttpExchangeObservation observation : httpObservations) {
			if (!scanId.equals(observation.scanId())) {
				throw invalid("All HTTP observations must belong to the same scan.");
			}
			if (httpByHop.put(observation.hopIndex(), observation) != null) {
				throw invalid("HTTP hop indexes must be unique within a fetch result.");
			}
			if (!observationIds.add(observation.observationId())) {
				throw invalid("Observation identifiers must be unique.");
			}
			if (!sha256(observation.body()).equals(observation.bodySha256())) {
				throw invalid("HTTP body checksum does not match the captured body.");
			}
			if (observation.duration().isNegative()) {
				throw invalid("HTTP observation duration must not be negative.");
			}
		}

		Set<Integer> tlsHops = new HashSet<>();
		for (TlsObservation observation : tlsObservations) {
			HttpExchangeObservation httpObservation = httpByHop.get(observation.hopIndex());
			if (httpObservation == null) {
				throw invalid("Every TLS observation must reference an HTTP hop.");
			}
			if (!scanId.equals(observation.scanId())
					|| !httpObservation.url().equals(observation.url())) {
				throw invalid("TLS and HTTP observations must share scan, hop and URL.");
			}
			if (!tlsHops.add(observation.hopIndex())) {
				throw invalid("A fetch result can contain only one TLS observation per hop.");
			}
			if (!observationIds.add(observation.observationId())) {
				throw invalid("Observation identifiers must be unique.");
			}
		}
		return new ValidatedEvidence(httpObservations, tlsObservations);
	}

	private BodyPlacement placeBody(HttpExchangeObservation observation) {
		byte[] body = observation.body();
		if (body.length <= inlineBodyMaxBytes) {
			return new BodyPlacement(body, null);
		}

		String objectKey = "scans/"
				+ observation.scanId()
				+ "/http/"
				+ observation.hopIndex()
				+ "/"
				+ observation.observationId()
				+ "-"
				+ observation.bodySha256()
				+ ".body";
		Instant retentionUntil = clock.instant().plus(artifactRetentionDays, ChronoUnit.DAYS);
		ArtifactWriteRequest request = new ArtifactWriteRequest(
				observation.scanId(),
				objectKey,
				mediaType(observation),
				body.length,
				ArtifactReference.Visibility.PRIVATE,
				retentionUntil);
		try {
			ArtifactReference artifact = artifactStore.write(request, new ByteArrayInputStream(body));
			if (!observation.bodySha256().equals(artifact.checksumSha256())) {
				throw new EvidencePersistenceException(
						EvidencePersistenceErrorCode.ARTIFACT_CHECKSUM_MISMATCH,
						"The artifact checksum does not match the HTTP observation.");
			}
			return new BodyPlacement(null, artifact.artifactId());
		}
		catch (IOException exception) {
			throw new EvidencePersistenceException(
					EvidencePersistenceErrorCode.ARTIFACT_WRITE_FAILED,
					"The HTTP body artifact could not be written.",
					exception);
		}
	}

	private static String mediaType(HttpExchangeObservation observation) {
		String mediaType = observation.headers().stream()
			.filter(header -> header.name().equalsIgnoreCase("Content-Type"))
			.map(header -> header.value().trim())
			.filter(value -> !value.isEmpty())
			.findFirst()
			.orElse(DEFAULT_MEDIA_TYPE);
		return mediaType.length() <= MEDIA_TYPE_MAX_LENGTH
				? mediaType
				: mediaType.substring(0, MEDIA_TYPE_MAX_LENGTH);
	}

	private static String sha256(byte[] value) {
		try {
			return HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(value));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available", exception);
		}
	}

	private static EvidencePersistenceException invalid(String message) {
		return new EvidencePersistenceException(
				EvidencePersistenceErrorCode.INVALID_FETCH_EVIDENCE,
				message);
	}

	private record BodyPlacement(byte[] inlineBody, ArtifactId artifactId) {
	}

	private record ValidatedEvidence(
			List<HttpExchangeObservation> httpObservations,
			List<TlsObservation> tlsObservations) {

		private ValidatedEvidence {
			httpObservations = List.copyOf(httpObservations);
			tlsObservations = List.copyOf(tlsObservations);
		}
	}
}
