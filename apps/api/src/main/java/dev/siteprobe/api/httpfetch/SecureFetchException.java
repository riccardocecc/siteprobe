package dev.siteprobe.api.httpfetch;

import java.util.List;
import java.util.Objects;

import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.observations.tls.TlsObservation;

public final class SecureFetchException extends RuntimeException {

	private final SecureFetchErrorCode code;
	private final List<HttpExchangeObservation> partialObservations;
	private final List<TlsObservation> partialTlsObservations;

	public SecureFetchException(
			SecureFetchErrorCode code,
			String message,
			List<HttpExchangeObservation> partialObservations) {
		super(message);
		this.code = Objects.requireNonNull(code, "code must not be null");
		this.partialObservations = List.copyOf(partialObservations);
		this.partialTlsObservations = List.of();
	}

	public SecureFetchException(
			SecureFetchErrorCode code,
			String message,
			List<HttpExchangeObservation> partialObservations,
			List<TlsObservation> partialTlsObservations) {
		super(message);
		this.code = Objects.requireNonNull(code, "code must not be null");
		this.partialObservations = List.copyOf(partialObservations);
		this.partialTlsObservations = List.copyOf(partialTlsObservations);
	}

	public SecureFetchException(
			SecureFetchErrorCode code,
			String message,
			List<HttpExchangeObservation> partialObservations,
			Throwable cause) {
		super(message, cause);
		this.code = Objects.requireNonNull(code, "code must not be null");
		this.partialObservations = List.copyOf(partialObservations);
		this.partialTlsObservations = List.of();
	}

	public SecureFetchException(
			SecureFetchErrorCode code,
			String message,
			List<HttpExchangeObservation> partialObservations,
			List<TlsObservation> partialTlsObservations,
			Throwable cause) {
		super(message, cause);
		this.code = Objects.requireNonNull(code, "code must not be null");
		this.partialObservations = List.copyOf(partialObservations);
		this.partialTlsObservations = List.copyOf(partialTlsObservations);
	}

	public SecureFetchErrorCode code() {
		return code;
	}

	public List<HttpExchangeObservation> partialObservations() {
		return partialObservations;
	}

	public List<TlsObservation> partialTlsObservations() {
		return partialTlsObservations;
	}
}
