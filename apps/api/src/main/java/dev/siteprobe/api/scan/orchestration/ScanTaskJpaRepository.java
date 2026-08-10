package dev.siteprobe.api.scan.orchestration;

import java.util.List;
import java.util.Collection;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ScanTaskJpaRepository extends JpaRepository<ScanTaskEntity, UUID> {

	List<ScanTaskEntity> findAllByScanId(UUID scanId);

	long countByScanId(UUID scanId);

	long countByScanIdAndStatusIn(UUID scanId, Collection<ScanTaskStatus> statuses);

	boolean existsByIdempotencyKey(String idempotencyKey);
}
