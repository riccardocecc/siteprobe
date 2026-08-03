package dev.siteprobe.api.artifacts.persistence;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import dev.siteprobe.api.artifacts.ArtifactId;
import dev.siteprobe.api.artifacts.ArtifactReference;
import dev.siteprobe.api.artifacts.ArtifactStore;
import dev.siteprobe.api.artifacts.ArtifactWriteRequest;
import dev.siteprobe.api.configuration.EvidencePersistenceProperties;
import dev.siteprobe.api.configuration.SiteProbeProperties;

@Component
public final class LocalFileArtifactStore implements ArtifactStore {

	private static final int BUFFER_SIZE = 8192;
	private static final String HMAC_ALGORITHM = "HmacSHA256";

	private final ArtifactJpaRepository repository;
	private final Path rootDirectory;
	private final URI publicBaseUrl;
	private final byte[] signedUrlSecret;
	private final Clock clock;

	@Autowired
	public LocalFileArtifactStore(
			ArtifactJpaRepository repository,
			EvidencePersistenceProperties evidenceProperties,
			SiteProbeProperties siteProbeProperties) {
		this(
				repository,
				evidenceProperties.artifactDirectory(),
				siteProbeProperties.publicBaseUrl(),
				evidenceProperties.signedUrlSecret(),
				Clock.systemUTC());
	}

	LocalFileArtifactStore(
			ArtifactJpaRepository repository,
			Path rootDirectory,
			URI publicBaseUrl,
			String signedUrlSecret,
			Clock clock) {
		this.repository = repository;
		this.rootDirectory = rootDirectory.toAbsolutePath().normalize();
		this.publicBaseUrl = publicBaseUrl;
		this.signedUrlSecret = signedUrlSecret.getBytes(StandardCharsets.UTF_8);
		this.clock = clock;
	}

	@Override
	public ArtifactReference write(ArtifactWriteRequest request, InputStream content) throws IOException {
		Objects.requireNonNull(request, "request must not be null");
		Objects.requireNonNull(content, "content must not be null");
		if (repository.findByObjectKey(request.objectKey()).isPresent()) {
			throw new IOException("An artifact already exists for object key " + request.objectKey());
		}

		Path destination = resolveObjectKey(request.objectKey());
		Files.createDirectories(destination.getParent());
		String checksum;
		try {
			checksum = writeNewFile(destination, content, request.expectedSizeBytes());
		}
		catch (IOException | RuntimeException exception) {
			Files.deleteIfExists(destination);
			throw exception;
		}

		ArtifactId artifactId = ArtifactId.create();
		ArtifactEntity entity = new ArtifactEntity(
				artifactId.value(),
				request.scanId().value(),
				request.objectKey(),
				request.mediaType(),
				checksum,
				request.expectedSizeBytes(),
				request.visibility(),
				request.retentionUntil(),
				clock.instant());
		try {
			ArtifactReference reference = repository.saveAndFlush(entity).toReference();
			deleteFileIfTransactionRollsBack(destination);
			return reference;
		}
		catch (RuntimeException exception) {
			Files.deleteIfExists(destination);
			throw exception;
		}
	}

	@Override
	public Optional<ArtifactReference> find(ArtifactId artifactId) {
		return repository.findById(artifactId.value()).map(ArtifactEntity::toReference);
	}

	@Override
	public InputStream read(ArtifactId artifactId) throws IOException {
		ArtifactEntity artifact = repository.findById(artifactId.value())
			.orElseThrow(() -> new FileNotFoundException("Artifact not found: " + artifactId.value()));
		Path path = resolveObjectKey(artifact.objectKey());
		if (!Files.isRegularFile(path)) {
			throw new FileNotFoundException("Artifact content not found: " + artifactId.value());
		}
		return Files.newInputStream(path, StandardOpenOption.READ);
	}

	@Override
	public URI createSignedReadUrl(ArtifactId artifactId, Duration validity) {
		Objects.requireNonNull(artifactId, "artifactId must not be null");
		Objects.requireNonNull(validity, "validity must not be null");
		if (validity.isZero() || validity.isNegative()) {
			throw new IllegalArgumentException("validity must be positive");
		}
		if (!repository.existsById(artifactId.value())) {
			throw new IllegalArgumentException("Artifact not found: " + artifactId.value());
		}

		long expires = clock.instant().plus(validity).getEpochSecond();
		String payload = artifactId.value() + ":" + expires;
		String signature = sign(payload);
		String base = publicBaseUrl.toString().replaceFirst("/+$", "");
		return URI.create(base
				+ "/api/v1/artifacts/"
				+ artifactId.value()
				+ "?expires="
				+ expires
				+ "&signature="
				+ signature);
	}

	private Path resolveObjectKey(String objectKey) {
		if (objectKey.isBlank() || objectKey.indexOf('\\') >= 0) {
			throw new IllegalArgumentException("objectKey must be a portable relative path");
		}
		Path relative = Path.of(objectKey).normalize();
		Path resolved = rootDirectory.resolve(relative).normalize();
		if (relative.isAbsolute()
				|| relative.startsWith("..")
				|| !resolved.startsWith(rootDirectory)
				|| resolved.equals(rootDirectory)) {
			throw new IllegalArgumentException("objectKey escapes the artifact directory");
		}
		return resolved;
	}

	private static String writeNewFile(
			Path destination,
			InputStream content,
			long expectedSize) throws IOException {
		MessageDigest digest = sha256();
		long written = 0;
		byte[] buffer = new byte[BUFFER_SIZE];
		try (OutputStream output = Files.newOutputStream(
				destination,
				StandardOpenOption.CREATE_NEW,
				StandardOpenOption.WRITE)) {
			while (true) {
				long remaining = expectedSize - written;
				int requested = remaining == 0
						? 1
						: (int) Math.min(buffer.length, remaining);
				int read = content.read(buffer, 0, requested);
				if (read < 0) {
					break;
				}
				if (read > remaining) {
					throw new IOException("Artifact content exceeds expectedSizeBytes");
				}
				output.write(buffer, 0, read);
				digest.update(buffer, 0, read);
				written += read;
			}
		}
		if (written != expectedSize) {
			throw new IOException("Artifact content does not match expectedSizeBytes");
		}
		return HexFormat.of().formatHex(digest.digest());
	}

	private void deleteFileIfTransactionRollsBack(Path path) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				if (status == TransactionSynchronization.STATUS_ROLLED_BACK) {
					try {
						Files.deleteIfExists(path);
					}
					catch (IOException ignored) {
						// A retention cleanup can remove an orphan if the filesystem is unavailable.
					}
				}
			}
		});
	}

	private String sign(String payload) {
		try {
			Mac mac = Mac.getInstance(HMAC_ALGORITHM);
			mac.init(new SecretKeySpec(signedUrlSecret, HMAC_ALGORITHM));
			return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException | InvalidKeyException exception) {
			throw new IllegalStateException("HMAC-SHA256 is not available", exception);
		}
	}

	private static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available", exception);
		}
	}
}
