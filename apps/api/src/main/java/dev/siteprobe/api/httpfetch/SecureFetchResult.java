package dev.siteprobe.api.httpfetch;

import java.util.List;
import java.util.Objects;

import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.observations.tls.TlsObservation;
import dev.siteprobe.api.targetsecurity.ValidatedTarget;

public record SecureFetchResult(
		List<HttpExchangeObservation> observations,
		List<TlsObservation> tlsObservations,
		ValidatedTarget finalTarget) {

	public SecureFetchResult {
		observations = List.copyOf(observations);
		tlsObservations = List.copyOf(tlsObservations);
		if (observations.isEmpty()) {
			throw new IllegalArgumentException("observations must not be empty");
		}
		Objects.requireNonNull(finalTarget, "finalTarget must not be null");
	}

	public SecureFetchResult(
			List<HttpExchangeObservation> observations,
			ValidatedTarget finalTarget) {
		this(observations, List.of(), finalTarget);
	}

	public HttpExchangeObservation finalObservation() {
		return observations.getLast();
	}
}
