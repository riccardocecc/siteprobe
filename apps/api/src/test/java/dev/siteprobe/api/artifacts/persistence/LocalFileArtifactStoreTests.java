package dev.siteprobe.api.artifacts.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.siteprobe.api.artifacts.ArtifactReference;
import dev.siteprobe.api.artifacts.ArtifactWriteRequest;
import dev.siteprobe.api.scan.domain.ScanId;

class LocalFileArtifactStoreTests {

	private static final Clock CLOCK = Clock.fixed(
			Instant.parse("2027-01-15T12:00:00Z"),
			ZoneOffset.UTC);

	@TempDir
	private Path directory;

	private ArtifactJpaRepository repository;
	private LocalFileArtifactStore store;

	@BeforeEach
	void setUp() {
		repository = mock(ArtifactJpaRepository.class);
		store = new LocalFileArtifactStore(
				repository,
				directory,
				URI.create("https://siteprobe.test"),
				"test-signing-secret-with-at-least-32-characters",
				CLOCK);
	}

	@Test
	void rejectsObjectKeysThatEscapeTheArtifactDirectory() {
		when(repository.findByObjectKey(any())).thenReturn(Optional.empty());

		assertThatThrownBy(() -> store.write(
				request("../outside.body", 4),
				new ByteArrayInputStream("body".getBytes(StandardCharsets.UTF_8))))
				.isInstanceOf(IllegalArgumentException.class);
		assertThat(regularFiles()).isZero();
	}

	@Test
	void rejectsOverwritesForAnExistingObjectKey() throws Exception {
		AtomicReference<ArtifactEntity> saved = new AtomicReference<>();
		when(repository.findByObjectKey("scan/body.bin"))
			.thenAnswer(invocation -> Optional.ofNullable(saved.get()));
		when(repository.saveAndFlush(any())).thenAnswer(invocation -> {
			ArtifactEntity entity = invocation.getArgument(0);
			saved.set(entity);
			return entity;
		});
		byte[] body = "body".getBytes(StandardCharsets.UTF_8);

		ArtifactReference first = store.write(
				request("scan/body.bin", body.length),
				new ByteArrayInputStream(body));

		assertThat(first.sizeBytes()).isEqualTo(body.length);
		assertThatThrownBy(() -> store.write(
				request("scan/body.bin", body.length),
				new ByteArrayInputStream(body)))
				.isInstanceOf(IOException.class)
				.hasMessageContaining("already exists");
		assertThat(regularFiles()).isEqualTo(1);
	}

	@Test
	void removesPartialContentWhenTheExpectedSizeDoesNotMatch() {
		when(repository.findByObjectKey(any())).thenReturn(Optional.empty());

		assertThatThrownBy(() -> store.write(
				request("scan/invalid.bin", 2),
				new ByteArrayInputStream("too long".getBytes(StandardCharsets.UTF_8))))
				.isInstanceOf(IOException.class)
				.hasMessageContaining("exceeds expectedSizeBytes");
		assertThat(regularFiles()).isZero();
	}

	private ArtifactWriteRequest request(String objectKey, long size) {
		return new ArtifactWriteRequest(
				ScanId.create(),
				objectKey,
				"application/octet-stream",
				size,
				ArtifactReference.Visibility.PRIVATE,
				CLOCK.instant().plusSeconds(3600));
	}

	private long regularFiles() {
		try (var paths = Files.walk(directory)) {
			return paths.filter(Files::isRegularFile).count();
		}
		catch (IOException exception) {
			throw new IllegalStateException(exception);
		}
	}
}
