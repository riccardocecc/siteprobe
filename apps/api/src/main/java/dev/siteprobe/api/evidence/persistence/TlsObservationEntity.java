package dev.siteprobe.api.evidence.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import dev.siteprobe.api.observations.tls.TlsObservation;

@Entity
@Table(name = "tls_observation")
final class TlsObservationEntity {

	@Id
	private UUID id;

	@Column(name = "scan_id", nullable = false)
	private UUID scanId;

	@Column(name = "http_observation_id", nullable = false, unique = true)
	private UUID httpObservationId;

	@Column(name = "hop_index", nullable = false)
	private int hopIndex;

	@Column(name = "url", nullable = false)
	private String url;

	@Column(name = "observed_at", nullable = false)
	private Instant observedAt;

	@Column(name = "protocol", nullable = false, length = 32)
	private String protocol;

	@Column(name = "cipher_suite", nullable = false, length = 160)
	private String cipherSuite;

	@Column(name = "peer_host", nullable = false)
	private String peerHost;

	@Column(name = "peer_port", nullable = false)
	private int peerPort;

	@Column(name = "session_valid", nullable = false)
	private boolean sessionValid;

	@Column(name = "trust_validated", nullable = false)
	private boolean trustValidated;

	@Column(name = "hostname_verified", nullable = false)
	private boolean hostnameVerified;

	@OneToMany(
			mappedBy = "tlsObservation",
			cascade = CascadeType.ALL,
			orphanRemoval = true,
			fetch = FetchType.LAZY)
	@OrderBy("chainIndex ASC")
	private List<TlsCertificateEntity> certificateChain = new ArrayList<>();

	protected TlsObservationEntity() {
	}

	static TlsObservationEntity from(
			TlsObservation observation,
			UUID httpObservationId) {
		TlsObservationEntity entity = new TlsObservationEntity();
		entity.id = observation.observationId();
		entity.scanId = observation.scanId().value();
		entity.httpObservationId = httpObservationId;
		entity.hopIndex = observation.hopIndex();
		entity.url = observation.url().toString();
		entity.observedAt = observation.observedAt();
		entity.protocol = observation.protocol();
		entity.cipherSuite = observation.cipherSuite();
		entity.peerHost = observation.peerHost();
		entity.peerPort = observation.peerPort();
		entity.sessionValid = observation.sessionValid();
		entity.trustValidated = observation.trustValidated();
		entity.hostnameVerified = observation.hostnameVerified();
		entity.certificateChain = observation.certificateChain().stream()
			.map(certificate -> TlsCertificateEntity.from(entity, certificate))
			.collect(java.util.stream.Collectors.toCollection(ArrayList::new));
		return entity;
	}

	UUID id() {
		return id;
	}
}
