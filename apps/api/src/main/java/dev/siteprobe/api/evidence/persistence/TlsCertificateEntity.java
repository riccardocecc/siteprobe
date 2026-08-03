package dev.siteprobe.api.evidence.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import dev.siteprobe.api.observations.tls.ObservedTlsCertificate;

@Entity
@Table(name = "tls_certificate_observation")
final class TlsCertificateEntity {

	@Id
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "tls_observation_id", nullable = false)
	private TlsObservationEntity tlsObservation;

	@Column(name = "chain_index", nullable = false)
	private int chainIndex;

	@Column(name = "version", nullable = false)
	private int version;

	@Column(name = "subject_distinguished_name", nullable = false)
	private String subjectDistinguishedName;

	@Column(name = "issuer_distinguished_name", nullable = false)
	private String issuerDistinguishedName;

	@Column(name = "serial_number_hex", nullable = false)
	private String serialNumberHex;

	@Column(name = "fingerprint_sha256", nullable = false, length = 64)
	private String fingerprintSha256;

	@Column(name = "signature_algorithm", nullable = false, length = 160)
	private String signatureAlgorithm;

	@Column(name = "public_key_algorithm", nullable = false, length = 80)
	private String publicKeyAlgorithm;

	@Column(name = "valid_from", nullable = false)
	private Instant validFrom;

	@Column(name = "valid_until", nullable = false)
	private Instant validUntil;

	@Column(name = "valid_at_observation_time", nullable = false)
	private boolean validAtObservationTime;

	@Column(name = "certificate_authority", nullable = false)
	private boolean certificateAuthority;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(
			name = "tls_certificate_dns_san",
			joinColumns = @JoinColumn(name = "tls_certificate_id"))
	@OrderColumn(name = "value_index")
	@Column(name = "value", nullable = false)
	private List<String> dnsSubjectAlternativeNames;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(
			name = "tls_certificate_ip_san",
			joinColumns = @JoinColumn(name = "tls_certificate_id"))
	@OrderColumn(name = "value_index")
	@Column(name = "value", nullable = false)
	private List<String> ipSubjectAlternativeNames;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(
			name = "tls_certificate_key_usage",
			joinColumns = @JoinColumn(name = "tls_certificate_id"))
	@OrderColumn(name = "value_index")
	@Column(name = "value", nullable = false, length = 80)
	private List<String> keyUsage;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(
			name = "tls_certificate_extended_key_usage",
			joinColumns = @JoinColumn(name = "tls_certificate_id"))
	@OrderColumn(name = "value_index")
	@Column(name = "value", nullable = false, length = 160)
	private List<String> extendedKeyUsageOids;

	protected TlsCertificateEntity() {
	}

	static TlsCertificateEntity from(
			TlsObservationEntity tlsObservation,
			ObservedTlsCertificate certificate) {
		TlsCertificateEntity entity = new TlsCertificateEntity();
		entity.id = UUID.randomUUID();
		entity.tlsObservation = tlsObservation;
		entity.chainIndex = certificate.chainIndex();
		entity.version = certificate.version();
		entity.subjectDistinguishedName = certificate.subjectDistinguishedName();
		entity.issuerDistinguishedName = certificate.issuerDistinguishedName();
		entity.serialNumberHex = certificate.serialNumberHex();
		entity.fingerprintSha256 = certificate.fingerprintSha256();
		entity.signatureAlgorithm = certificate.signatureAlgorithm();
		entity.publicKeyAlgorithm = certificate.publicKeyAlgorithm();
		entity.validFrom = certificate.validFrom();
		entity.validUntil = certificate.validUntil();
		entity.validAtObservationTime = certificate.validAtObservationTime();
		entity.certificateAuthority = certificate.certificateAuthority();
		entity.dnsSubjectAlternativeNames = certificate.dnsSubjectAlternativeNames();
		entity.ipSubjectAlternativeNames = certificate.ipSubjectAlternativeNames();
		entity.keyUsage = certificate.keyUsage();
		entity.extendedKeyUsageOids = certificate.extendedKeyUsageOids();
		return entity;
	}
}
