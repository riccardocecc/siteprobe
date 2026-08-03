package dev.siteprobe.api.observations.tls;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import dev.siteprobe.api.observations.Observation;
import dev.siteprobe.api.observations.ObservationType;
import dev.siteprobe.api.scan.domain.ScanId;

public record TlsObservation(
		UUID observationId,
		ScanId scanId,
		int hopIndex,
		URI url,
		Instant observedAt,
		String protocol,
		String cipherSuite,
		String peerHost,
		int peerPort,
		boolean sessionValid,
		boolean trustValidated,
		boolean hostnameVerified,
		List<ObservedTlsCertificate> certificateChain) implements Observation {

	public TlsObservation {
		Objects.requireNonNull(observationId, "observationId must not be null");
		Objects.requireNonNull(scanId, "scanId must not be null");
		if (hopIndex < 0) {
			throw new IllegalArgumentException("hopIndex must not be negative");
		}
		Objects.requireNonNull(url, "url must not be null");
		Objects.requireNonNull(observedAt, "observedAt must not be null");
		Objects.requireNonNull(protocol, "protocol must not be null");
		Objects.requireNonNull(cipherSuite, "cipherSuite must not be null");
		Objects.requireNonNull(peerHost, "peerHost must not be null");
		if (peerPort < 1 || peerPort > 65535) {
			throw new IllegalArgumentException("peerPort is outside the valid range");
		}
		certificateChain = List.copyOf(certificateChain);
		if (certificateChain.isEmpty()) {
			throw new IllegalArgumentException("certificateChain must not be empty");
		}
	}

	@Override
	public ObservationType type() {
		return ObservationType.TLS;
	}
}
