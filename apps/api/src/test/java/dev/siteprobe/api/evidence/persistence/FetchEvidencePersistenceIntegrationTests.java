package dev.siteprobe.api.evidence.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import dev.siteprobe.api.TestcontainersConfiguration;
import dev.siteprobe.api.artifacts.ArtifactReference;
import dev.siteprobe.api.artifacts.ArtifactStore;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.observations.http.ObservedHttpHeader;
import dev.siteprobe.api.observations.tls.ObservedTlsCertificate;
import dev.siteprobe.api.observations.tls.TlsObservation;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.targetsecurity.ValidatedTarget;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class FetchEvidencePersistenceIntegrationTests {

	private static final Path ARTIFACT_DIRECTORY = Path.of(
			System.getProperty("java.io.tmpdir"),
			"siteprobe-evidence-tests-" + UUID.randomUUID());
	private static final Instant OBSERVED_AT = Instant.parse("2027-01-15T12:00:00Z");
	private static final InetAddress PUBLIC_ADDRESS = address("93.184.216.34");

	@Autowired
	private FetchEvidencePersistenceService persistenceService;

	@Autowired
	private ArtifactStore artifactStore;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@DynamicPropertySource
	static void evidenceProperties(DynamicPropertyRegistry registry) {
		registry.add("siteprobe.evidence.inline-body-max-bytes", () -> 8);
		registry.add(
				"siteprobe.evidence.artifact-directory",
				() -> ARTIFACT_DIRECTORY.toString());
	}

	@BeforeEach
	void cleanPersistence() throws Exception {
		jdbcTemplate.execute("TRUNCATE TABLE http_observation, artifact, scan CASCADE");
		deleteArtifactFiles();
	}

	@AfterAll
	static void removeArtifactDirectory() throws Exception {
		if (!Files.exists(ARTIFACT_DIRECTORY)) {
			return;
		}
		try (var paths = Files.walk(ARTIFACT_DIRECTORY)) {
			for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	@Test
	void persistsInlineAndArtifactBodiesWithDetailedTlsEvidence() throws Exception {
		ScanId scanId = ScanId.create();
		insertScan(scanId);
		byte[] inlineBody = "small".getBytes(StandardCharsets.UTF_8);
		byte[] artifactBody = "this body is stored outside postgres"
			.getBytes(StandardCharsets.UTF_8);
		HttpExchangeObservation firstHttp = httpObservation(
				scanId,
				UUID.randomUUID(),
				0,
				"https://example.com/start",
				inlineBody);
		HttpExchangeObservation secondHttp = httpObservation(
				scanId,
				UUID.randomUUID(),
				1,
				"https://example.com/final",
				artifactBody);
		TlsObservation firstTls = tlsObservation(scanId, 0, firstHttp.url(), "TLSv1.3");
		TlsObservation secondTls = tlsObservation(scanId, 1, secondHttp.url(), "TLSv1.2");

		PersistedFetchEvidence persisted = persistenceService.persist(new SecureFetchResult(
				List.of(firstHttp, secondHttp),
				List.of(firstTls, secondTls),
				finalTarget(secondHttp.url())));

		assertThat(persisted.httpObservationIds())
			.containsExactly(firstHttp.observationId(), secondHttp.observationId());
		assertThat(persisted.tlsObservationIds())
			.containsExactly(firstTls.observationId(), secondTls.observationId());
		assertThat(persisted.artifactIds()).hasSize(1);
		assertThat(count("http_observation")).isEqualTo(2);
		assertThat(count("http_observation_header")).isEqualTo(2);
		assertThat(count("http_observation_approved_address")).isEqualTo(2);
		assertThat(count("tls_observation")).isEqualTo(2);
		assertThat(count("tls_certificate_observation")).isEqualTo(2);
		assertThat(count("tls_certificate_dns_san")).isEqualTo(4);
		assertThat(count("artifact")).isEqualTo(1);

		assertThat(jdbcTemplate.queryForObject(
				"SELECT body_storage FROM http_observation WHERE id = ?",
				String.class,
				firstHttp.observationId())).isEqualTo("INLINE");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT inline_body FROM http_observation WHERE id = ?",
				byte[].class,
				firstHttp.observationId())).isEqualTo(inlineBody);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT body_storage FROM http_observation WHERE id = ?",
				String.class,
				secondHttp.observationId())).isEqualTo("ARTIFACT");

		ArtifactReference artifact = artifactStore.find(persisted.artifactIds().getFirst())
			.orElseThrow();
		assertThat(artifact.checksumSha256()).isEqualTo(secondHttp.bodySha256());
		assertThat(artifact.mediaType()).isEqualTo("text/html; charset=utf-8");
		try (InputStream input = artifactStore.read(artifact.artifactId())) {
			assertThat(input.readAllBytes()).isEqualTo(artifactBody);
		}
		assertThat(artifactStore.createSignedReadUrl(
				artifact.artifactId(),
				Duration.ofMinutes(5)).toString())
				.startsWith("http://localhost:3000/api/v1/artifacts/")
				.contains("expires=", "signature=");
		assertThat(regularArtifactFiles()).isEqualTo(1);
	}

	@Test
	void rollsBackDatabaseAndArtifactFileWhenTlsPersistenceFails() throws Exception {
		ScanId scanId = ScanId.create();
		insertScan(scanId);
		HttpExchangeObservation http = httpObservation(
				scanId,
				UUID.randomUUID(),
				0,
				"https://example.com/",
				"body larger than threshold".getBytes(StandardCharsets.UTF_8));
		TlsObservation invalidTls = tlsObservation(
				scanId,
				0,
				http.url(),
				"T".repeat(33));

		assertThatThrownBy(() -> persistenceService.persist(new SecureFetchResult(
				List.of(http),
				List.of(invalidTls),
				finalTarget(http.url()))))
				.isInstanceOf(DataIntegrityViolationException.class);

		assertThat(count("http_observation")).isZero();
		assertThat(count("tls_observation")).isZero();
		assertThat(count("artifact")).isZero();
		assertThat(regularArtifactFiles()).isZero();
	}

	@Test
	void rejectsTamperedBodyEvidenceBeforeWritingAnything() throws Exception {
		ScanId scanId = ScanId.create();
		insertScan(scanId);
		byte[] body = "tampered body".getBytes(StandardCharsets.UTF_8);
		HttpExchangeObservation observation = new HttpExchangeObservation(
				UUID.randomUUID(),
				scanId,
				0,
				URI.create("https://example.com/"),
				List.of(PUBLIC_ADDRESS),
				PUBLIC_ADDRESS,
				443,
				OBSERVED_AT,
				Duration.ofMillis(25),
				200,
				"OK",
				"HTTP/1.1",
				List.of(),
				body,
				"0".repeat(64),
				false,
				body.length);

		assertThatThrownBy(() -> persistenceService.persist(new SecureFetchResult(
				List.of(observation),
				List.of(),
				finalTarget(observation.url()))))
				.isInstanceOfSatisfying(
						EvidencePersistenceException.class,
						error -> assertThat(error.code())
							.isEqualTo(EvidencePersistenceErrorCode.INVALID_FETCH_EVIDENCE));
		assertThat(count("http_observation")).isZero();
		assertThat(count("artifact")).isZero();
	}

	private HttpExchangeObservation httpObservation(
			ScanId scanId,
			UUID observationId,
			int hopIndex,
			String url,
			byte[] body) {
		return new HttpExchangeObservation(
				observationId,
				scanId,
				hopIndex,
				URI.create(url),
				List.of(PUBLIC_ADDRESS),
				PUBLIC_ADDRESS,
				443,
				OBSERVED_AT.plusSeconds(hopIndex),
				Duration.ofMillis(25),
				200,
				"OK",
				"HTTP/1.1",
				List.of(new ObservedHttpHeader(
						"Content-Type",
						"text/html; charset=utf-8",
						false)),
				body,
				sha256(body),
				false,
				body.length);
	}

	private TlsObservation tlsObservation(
			ScanId scanId,
			int hopIndex,
			URI url,
			String protocol) {
		ObservedTlsCertificate certificate = new ObservedTlsCertificate(
				0,
				3,
				"CN=example.com,O=SiteProbe Test,C=IT",
				"CN=SiteProbe Test CA,O=SiteProbe Test,C=IT",
				"ABC123",
				"a".repeat(64),
				"SHA256withRSA",
				"RSA",
				Instant.parse("2026-01-01T00:00:00Z"),
				Instant.parse("2030-01-01T00:00:00Z"),
				true,
				false,
				List.of("example.com", "www.example.com"),
				List.of("93.184.216.34"),
				List.of("DIGITAL_SIGNATURE"),
				List.of("1.3.6.1.5.5.7.3.1"));
		return new TlsObservation(
				UUID.randomUUID(),
				scanId,
				hopIndex,
				url,
				OBSERVED_AT.plusSeconds(hopIndex),
				protocol,
				"TLS_AES_128_GCM_SHA256",
				"example.com",
				443,
				true,
				true,
				true,
				List.of(certificate));
	}

	private static ValidatedTarget finalTarget(URI uri) {
		return new ValidatedTarget(
				uri,
				uri,
				uri.getHost(),
				List.of(PUBLIC_ADDRESS),
				OBSERVED_AT);
	}

	private void insertScan(ScanId scanId) {
		jdbcTemplate.update(
				"""
				INSERT INTO scan (
				    id, requested_url, normalized_url, target_host_hash, profile, status,
				    config, cancel_token_hash, ruleset_version, created_at, deadline_at
				) VALUES (?, ?, ?, ?, 'QUICK', 'VALIDATING', '{}'::jsonb, ?, '1.0.0', ?, ?)
				""",
				scanId.value(),
				"https://example.com/",
				"https://example.com/",
				"a".repeat(64),
				"b".repeat(64),
				Timestamp.from(OBSERVED_AT),
				Timestamp.from(OBSERVED_AT.plus(Duration.ofMinutes(20))));
	}

	private long count(String table) {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
	}

	private static long regularArtifactFiles() throws Exception {
		if (!Files.exists(ARTIFACT_DIRECTORY)) {
			return 0;
		}
		try (var paths = Files.walk(ARTIFACT_DIRECTORY)) {
			return paths.filter(Files::isRegularFile).count();
		}
	}

	private static void deleteArtifactFiles() throws Exception {
		if (!Files.exists(ARTIFACT_DIRECTORY)) {
			return;
		}
		try (var paths = Files.walk(ARTIFACT_DIRECTORY)) {
			for (Path path : paths
					.filter(candidate -> !candidate.equals(ARTIFACT_DIRECTORY))
					.sorted(Comparator.reverseOrder())
					.toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	private static String sha256(byte[] value) {
		try {
			return HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(value));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException(exception);
		}
	}

	private static InetAddress address(String value) {
		try {
			return InetAddress.getByName(value);
		}
		catch (Exception exception) {
			throw new IllegalArgumentException(exception);
		}
	}
}
