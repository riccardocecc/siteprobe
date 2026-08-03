package dev.siteprobe.api.observations.tls;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record ObservedTlsCertificate(
		int chainIndex,
		int version,
		String subjectDistinguishedName,
		String issuerDistinguishedName,
		String serialNumberHex,
		String fingerprintSha256,
		String signatureAlgorithm,
		String publicKeyAlgorithm,
		Instant validFrom,
		Instant validUntil,
		boolean validAtObservationTime,
		boolean certificateAuthority,
		List<String> dnsSubjectAlternativeNames,
		List<String> ipSubjectAlternativeNames,
		List<String> keyUsage,
		List<String> extendedKeyUsageOids) {

	public ObservedTlsCertificate {
		if (chainIndex < 0) {
			throw new IllegalArgumentException("chainIndex must not be negative");
		}
		if (version < 1) {
			throw new IllegalArgumentException("version must be positive");
		}
		Objects.requireNonNull(subjectDistinguishedName, "subjectDistinguishedName must not be null");
		Objects.requireNonNull(issuerDistinguishedName, "issuerDistinguishedName must not be null");
		Objects.requireNonNull(serialNumberHex, "serialNumberHex must not be null");
		Objects.requireNonNull(fingerprintSha256, "fingerprintSha256 must not be null");
		Objects.requireNonNull(signatureAlgorithm, "signatureAlgorithm must not be null");
		Objects.requireNonNull(publicKeyAlgorithm, "publicKeyAlgorithm must not be null");
		Objects.requireNonNull(validFrom, "validFrom must not be null");
		Objects.requireNonNull(validUntil, "validUntil must not be null");
		dnsSubjectAlternativeNames = List.copyOf(dnsSubjectAlternativeNames);
		ipSubjectAlternativeNames = List.copyOf(ipSubjectAlternativeNames);
		keyUsage = List.copyOf(keyUsage);
		extendedKeyUsageOids = List.copyOf(extendedKeyUsageOids);
	}
}
