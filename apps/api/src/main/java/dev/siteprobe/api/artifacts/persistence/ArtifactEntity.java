package dev.siteprobe.api.artifacts.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import dev.siteprobe.api.artifacts.ArtifactId;
import dev.siteprobe.api.artifacts.ArtifactReference;
import dev.siteprobe.api.scan.domain.ScanId;

@Entity
@Table(name = "artifact")
final class ArtifactEntity {

	@Id
	private UUID id;

	@Column(name = "scan_id", nullable = false)
	private UUID scanId;

	@Column(name = "object_key", nullable = false, unique = true)
	private String objectKey;

	@Column(name = "media_type", nullable = false, length = 160)
	private String mediaType;

	@Column(name = "checksum_sha256", nullable = false, length = 64)
	private String checksumSha256;

	@Column(name = "size_bytes", nullable = false)
	private long sizeBytes;

	@Enumerated(EnumType.STRING)
	@Column(name = "visibility", nullable = false, length = 16)
	private ArtifactReference.Visibility visibility;

	@Column(name = "retention_until", nullable = false)
	private Instant retentionUntil;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected ArtifactEntity() {
	}

	ArtifactEntity(
			UUID id,
			UUID scanId,
			String objectKey,
			String mediaType,
			String checksumSha256,
			long sizeBytes,
			ArtifactReference.Visibility visibility,
			Instant retentionUntil,
			Instant createdAt) {
		this.id = id;
		this.scanId = scanId;
		this.objectKey = objectKey;
		this.mediaType = mediaType;
		this.checksumSha256 = checksumSha256;
		this.sizeBytes = sizeBytes;
		this.visibility = visibility;
		this.retentionUntil = retentionUntil;
		this.createdAt = createdAt;
	}

	ArtifactReference toReference() {
		return new ArtifactReference(
				new ArtifactId(id),
				new ScanId(scanId),
				objectKey,
				mediaType,
				checksumSha256,
				sizeBytes,
				visibility,
				retentionUntil);
	}

	String objectKey() {
		return objectKey;
	}
}
