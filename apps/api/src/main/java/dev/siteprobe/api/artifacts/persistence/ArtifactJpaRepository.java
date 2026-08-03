package dev.siteprobe.api.artifacts.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface ArtifactJpaRepository extends JpaRepository<ArtifactEntity, UUID> {

	Optional<ArtifactEntity> findByObjectKey(String objectKey);
}
