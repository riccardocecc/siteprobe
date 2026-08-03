package dev.siteprobe.api.httpfetch;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import javax.security.auth.x500.X500Principal;

import dev.siteprobe.api.observations.tls.ObservedTlsCertificate;
import dev.siteprobe.api.observations.tls.TlsObservation;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.targetsecurity.ValidatedTarget;

final class TlsObservationFactory {

	private static final List<String> KEY_USAGE_NAMES = List.of(
			"DIGITAL_SIGNATURE",
			"CONTENT_COMMITMENT",
			"KEY_ENCIPHERMENT",
			"DATA_ENCIPHERMENT",
			"KEY_AGREEMENT",
			"KEY_CERT_SIGN",
			"CRL_SIGN",
			"ENCIPHER_ONLY",
			"DECIPHER_ONLY");

	private TlsObservationFactory() {
	}

	static Optional<TlsObservation> create(
			ScanId scanId,
			int hopIndex,
			ValidatedTarget target,
			HttpTransportResponse response) {
		return response.tlsSession().map(session -> new TlsObservation(
				UUID.randomUUID(),
				scanId,
				hopIndex,
				target.normalizedUri(),
				response.startedAt(),
				session.protocol(),
				session.cipherSuite(),
				session.peerHost(),
				session.peerPort(),
				session.sessionValid(),
				true,
				true,
				certificates(session.peerCertificateChain(), response.startedAt())));
	}

	private static List<ObservedTlsCertificate> certificates(
			List<X509Certificate> chain,
			Instant observedAt) {
		List<ObservedTlsCertificate> observations = new ArrayList<>(chain.size());
		for (int index = 0; index < chain.size(); index++) {
			observations.add(certificate(index, chain.get(index), observedAt));
		}
		return List.copyOf(observations);
	}

	private static ObservedTlsCertificate certificate(
			int chainIndex,
			X509Certificate certificate,
			Instant observedAt) {
		SubjectAlternativeNames subjectAlternativeNames = subjectAlternativeNames(certificate);
		Instant validFrom = certificate.getNotBefore().toInstant();
		Instant validUntil = certificate.getNotAfter().toInstant();
		return new ObservedTlsCertificate(
				chainIndex,
				certificate.getVersion(),
				certificate.getSubjectX500Principal().getName(X500Principal.RFC2253),
				certificate.getIssuerX500Principal().getName(X500Principal.RFC2253),
				certificate.getSerialNumber().toString(16).toUpperCase(Locale.ROOT),
				fingerprint(certificate),
				certificate.getSigAlgName(),
				certificate.getPublicKey().getAlgorithm(),
				validFrom,
				validUntil,
				!observedAt.isBefore(validFrom) && !observedAt.isAfter(validUntil),
				certificate.getBasicConstraints() >= 0,
				subjectAlternativeNames.dnsNames(),
				subjectAlternativeNames.ipAddresses(),
				keyUsage(certificate),
				extendedKeyUsage(certificate));
	}

	private static String fingerprint(X509Certificate certificate) {
		try {
			return HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available", exception);
		}
		catch (CertificateEncodingException exception) {
			throw new IllegalStateException("The peer certificate cannot be encoded", exception);
		}
	}

	private static SubjectAlternativeNames subjectAlternativeNames(X509Certificate certificate) {
		List<String> dnsNames = new ArrayList<>();
		List<String> ipAddresses = new ArrayList<>();
		try {
			Collection<List<?>> names = certificate.getSubjectAlternativeNames();
			if (names == null) {
				return new SubjectAlternativeNames(List.of(), List.of());
			}
			for (List<?> name : names) {
				if (name.size() < 2 || !(name.getFirst() instanceof Integer type)) {
					continue;
				}
				if (type == 2 && name.get(1) instanceof String dnsName) {
					dnsNames.add(dnsName);
				}
				else if (type == 7) {
					ipAddress(name.get(1)).ifPresent(ipAddresses::add);
				}
			}
		}
		catch (CertificateParsingException ignored) {
			return new SubjectAlternativeNames(List.of(), List.of());
		}
		return new SubjectAlternativeNames(dnsNames, ipAddresses);
	}

	private static Optional<String> ipAddress(Object value) {
		if (value instanceof String address) {
			return Optional.of(address);
		}
		if (value instanceof byte[] bytes) {
			try {
				return Optional.of(InetAddress.getByAddress(bytes).getHostAddress());
			}
			catch (UnknownHostException ignored) {
				return Optional.empty();
			}
		}
		return Optional.empty();
	}

	private static List<String> keyUsage(X509Certificate certificate) {
		boolean[] enabled = certificate.getKeyUsage();
		if (enabled == null) {
			return List.of();
		}
		List<String> result = new ArrayList<>();
		for (int index = 0; index < Math.min(enabled.length, KEY_USAGE_NAMES.size()); index++) {
			if (enabled[index]) {
				result.add(KEY_USAGE_NAMES.get(index));
			}
		}
		return List.copyOf(result);
	}

	private static List<String> extendedKeyUsage(X509Certificate certificate) {
		try {
			List<String> usage = certificate.getExtendedKeyUsage();
			return usage == null ? List.of() : List.copyOf(usage);
		}
		catch (CertificateParsingException ignored) {
			return List.of();
		}
	}

	private record SubjectAlternativeNames(
			List<String> dnsNames,
			List<String> ipAddresses) {

		private SubjectAlternativeNames {
			dnsNames = List.copyOf(dnsNames);
			ipAddresses = List.copyOf(ipAddresses);
		}
	}
}
