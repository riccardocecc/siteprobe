package dev.siteprobe.api.observations.http;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import dev.siteprobe.api.observations.Observation;
import dev.siteprobe.api.observations.ObservationType;
import dev.siteprobe.api.scan.domain.ScanId;

public record HttpExchangeObservation(
		UUID observationId,
		ScanId scanId,
		int hopIndex,
		URI url,
		List<InetAddress> approvedAddresses,
		InetAddress remoteAddress,
		int remotePort,
		Instant observedAt,
		Duration duration,
		int statusCode,
		String reasonPhrase,
		String protocol,
		List<ObservedHttpHeader> headers,
		byte[] body,
		String bodySha256,
		boolean bodyTruncated,
		long declaredContentLength) implements Observation {

	public HttpExchangeObservation {
		Objects.requireNonNull(observationId, "observationId must not be null");
		Objects.requireNonNull(scanId, "scanId must not be null");
		if (hopIndex < 0) {
			throw new IllegalArgumentException("hopIndex must not be negative");
		}
		Objects.requireNonNull(url, "url must not be null");
		approvedAddresses = List.copyOf(approvedAddresses);
		Objects.requireNonNull(remoteAddress, "remoteAddress must not be null");
		if (remotePort < 1 || remotePort > 65535) {
			throw new IllegalArgumentException("remotePort is outside the valid range");
		}
		Objects.requireNonNull(observedAt, "observedAt must not be null");
		Objects.requireNonNull(duration, "duration must not be null");
		if (statusCode < 100 || statusCode > 999) {
			throw new IllegalArgumentException("statusCode is outside the HTTP range");
		}
		reasonPhrase = reasonPhrase == null ? "" : reasonPhrase;
		Objects.requireNonNull(protocol, "protocol must not be null");
		headers = List.copyOf(headers);
		body = Arrays.copyOf(body, body.length);
		Objects.requireNonNull(bodySha256, "bodySha256 must not be null");
	}

	@Override
	public byte[] body() {
		return Arrays.copyOf(body, body.length);
	}

	@Override
	public ObservationType type() {
		return ObservationType.HTTP_EXCHANGE;
	}
}
