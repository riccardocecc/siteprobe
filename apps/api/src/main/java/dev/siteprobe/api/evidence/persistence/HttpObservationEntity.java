package dev.siteprobe.api.evidence.persistence;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import dev.siteprobe.api.artifacts.ArtifactId;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;

@Entity
@Table(name = "http_observation")
final class HttpObservationEntity {

	@Id
	private UUID id;

	@Column(name = "scan_id", nullable = false)
	private UUID scanId;

	@Column(name = "hop_index", nullable = false)
	private int hopIndex;

	@Column(name = "url", nullable = false)
	private String url;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(
			name = "http_observation_approved_address",
			joinColumns = @JoinColumn(name = "http_observation_id"))
	@OrderColumn(name = "address_index")
	@Column(name = "address_value", nullable = false)
	private List<String> approvedAddresses;

	@Column(name = "remote_address", nullable = false)
	private String remoteAddress;

	@Column(name = "remote_port", nullable = false)
	private int remotePort;

	@Column(name = "observed_at", nullable = false)
	private Instant observedAt;

	@Column(name = "duration_millis", nullable = false)
	private long durationMillis;

	@Column(name = "status_code", nullable = false)
	private int statusCode;

	@Column(name = "reason_phrase", nullable = false)
	private String reasonPhrase;

	@Column(name = "protocol", nullable = false, length = 32)
	private String protocol;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(
			name = "http_observation_header",
			joinColumns = @JoinColumn(name = "http_observation_id"))
	@OrderColumn(name = "header_index")
	private List<PersistedHttpHeader> headers;

	@Column(name = "body_sha256", nullable = false, length = 64)
	private String bodySha256;

	@Column(name = "body_truncated", nullable = false)
	private boolean bodyTruncated;

	@Column(name = "declared_content_length", nullable = false)
	private long declaredContentLength;

	@Column(name = "captured_body_size", nullable = false)
	private long capturedBodySize;

	@Enumerated(EnumType.STRING)
	@Column(name = "body_storage", nullable = false, length = 16)
	private BodyStorage bodyStorage;

	@Column(name = "inline_body")
	private byte[] inlineBody;

	@Column(name = "artifact_id")
	private UUID artifactId;

	protected HttpObservationEntity() {
	}

	static HttpObservationEntity from(
			HttpExchangeObservation observation,
			byte[] inlineBody,
			ArtifactId artifactId) {
		HttpObservationEntity entity = new HttpObservationEntity();
		entity.id = observation.observationId();
		entity.scanId = observation.scanId().value();
		entity.hopIndex = observation.hopIndex();
		entity.url = observation.url().toString();
		entity.approvedAddresses = observation.approvedAddresses().stream()
			.map(address -> address.getHostAddress())
			.toList();
		entity.remoteAddress = observation.remoteAddress().getHostAddress();
		entity.remotePort = observation.remotePort();
		entity.observedAt = observation.observedAt();
		entity.durationMillis = observation.duration().toMillis();
		entity.statusCode = observation.statusCode();
		entity.reasonPhrase = observation.reasonPhrase();
		entity.protocol = observation.protocol();
		entity.headers = observation.headers().stream()
			.map(PersistedHttpHeader::from)
			.toList();
		entity.bodySha256 = observation.bodySha256();
		entity.bodyTruncated = observation.bodyTruncated();
		entity.declaredContentLength = observation.declaredContentLength();
		entity.capturedBodySize = observation.body().length;
		entity.bodyStorage = artifactId == null ? BodyStorage.INLINE : BodyStorage.ARTIFACT;
		entity.inlineBody = inlineBody == null ? null : Arrays.copyOf(inlineBody, inlineBody.length);
		entity.artifactId = artifactId == null ? null : artifactId.value();
		return entity;
	}

	UUID id() {
		return id;
	}

	private enum BodyStorage {
		INLINE,
		ARTIFACT
	}
}
