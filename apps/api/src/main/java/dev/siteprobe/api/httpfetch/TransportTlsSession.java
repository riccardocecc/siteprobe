package dev.siteprobe.api.httpfetch;

import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Objects;

/**
 * Verified TLS session data captured by the HTTP transport before the
 * connection is released.
 */
public record TransportTlsSession(
		String protocol,
		String cipherSuite,
		String peerHost,
		int peerPort,
		boolean sessionValid,
		List<X509Certificate> peerCertificateChain) {

	public TransportTlsSession {
		Objects.requireNonNull(protocol, "protocol must not be null");
		Objects.requireNonNull(cipherSuite, "cipherSuite must not be null");
		Objects.requireNonNull(peerHost, "peerHost must not be null");
		if (peerPort < 1 || peerPort > 65535) {
			throw new IllegalArgumentException("peerPort is outside the valid range");
		}
		peerCertificateChain = List.copyOf(peerCertificateChain);
		if (peerCertificateChain.isEmpty()) {
			throw new IllegalArgumentException("peerCertificateChain must not be empty");
		}
	}
}
