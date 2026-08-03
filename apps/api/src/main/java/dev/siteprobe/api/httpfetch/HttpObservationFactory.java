package dev.siteprobe.api.httpfetch;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.targetsecurity.ValidatedTarget;

final class HttpObservationFactory {

	private HttpObservationFactory() {
	}

	static HttpExchangeObservation create(
			ScanId scanId,
			int hopIndex,
			ValidatedTarget target,
			HttpTransportResponse response) {
		byte[] body = response.body();
		return new HttpExchangeObservation(
				UUID.randomUUID(),
				scanId,
				hopIndex,
				target.normalizedUri(),
				target.resolvedAddresses(),
				response.remoteAddress(),
				response.remotePort(),
				response.startedAt(),
				response.duration(),
				response.statusCode(),
				response.reasonPhrase(),
				response.protocol(),
				response.headers().stream()
					.map(HttpHeaderRedactor::redact)
					.toList(),
				body,
				sha256(body),
				response.bodyTruncated(),
				response.declaredContentLength());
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
}
