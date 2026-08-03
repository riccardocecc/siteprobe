package dev.siteprobe.api.httpfetch;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record HttpTransportResponse(
		int statusCode,
		String reasonPhrase,
		String protocol,
		List<TransportHeader> headers,
		byte[] body,
		boolean bodyTruncated,
		long declaredContentLength,
		InetAddress remoteAddress,
		int remotePort,
		Instant startedAt,
		Duration duration,
		Optional<TransportTlsSession> tlsSession) {

	public HttpTransportResponse {
		if (statusCode < 100 || statusCode > 999) {
			throw new IllegalArgumentException("statusCode is outside the HTTP range");
		}
		reasonPhrase = reasonPhrase == null ? "" : reasonPhrase;
		Objects.requireNonNull(protocol, "protocol must not be null");
		headers = List.copyOf(headers);
		body = Arrays.copyOf(body, body.length);
		Objects.requireNonNull(remoteAddress, "remoteAddress must not be null");
		if (remotePort < 1 || remotePort > 65535) {
			throw new IllegalArgumentException("remotePort is outside the valid range");
		}
		Objects.requireNonNull(startedAt, "startedAt must not be null");
		Objects.requireNonNull(duration, "duration must not be null");
		Objects.requireNonNull(tlsSession, "tlsSession must not be null");
	}

	public HttpTransportResponse(
			int statusCode,
			String reasonPhrase,
			String protocol,
			List<TransportHeader> headers,
			byte[] body,
			boolean bodyTruncated,
			long declaredContentLength,
			InetAddress remoteAddress,
			int remotePort,
			Instant startedAt,
			Duration duration) {
		this(
				statusCode,
				reasonPhrase,
				protocol,
				headers,
				body,
				bodyTruncated,
				declaredContentLength,
				remoteAddress,
				remotePort,
				startedAt,
				duration,
				Optional.empty());
	}

	@Override
	public byte[] body() {
		return Arrays.copyOf(body, body.length);
	}

	public Optional<String> firstHeader(String name) {
		return headers.stream()
			.filter(header -> header.name().equalsIgnoreCase(name))
			.map(TransportHeader::value)
			.findFirst();
	}
}
