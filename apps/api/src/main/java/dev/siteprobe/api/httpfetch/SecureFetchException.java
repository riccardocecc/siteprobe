package dev.siteprobe.api.httpfetch;

import java.util.List;
import java.util.Objects;

import dev.siteprobe.api.observations.http.HttpExchangeObservation;

public final class SecureFetchException extends RuntimeException {

	private final SecureFetchErrorCode code;
	private final List<HttpExchangeObservation> partialObservations;

	public SecureFetchException(
			SecureFetchErrorCode code,
			String message,
			List<HttpExchangeObservation> partialObservations) {
		super(message);
		this.code = Objects.requireNonNull(code, "code must not be null");
		this.partialObservations = List.copyOf(partialObservations);
	}

	public SecureFetchException(
			SecureFetchErrorCode code,
			String message,
			List<HttpExchangeObservation> partialObservations,
			Throwable cause) {
		super(message, cause);
		this.code = Objects.requireNonNull(code, "code must not be null");
		this.partialObservations = List.copyOf(partialObservations);
	}

	public SecureFetchErrorCode code() {
		return code;
	}

	public List<HttpExchangeObservation> partialObservations() {
		return partialObservations;
	}
}
