package dev.siteprobe.api.scan.orchestration;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ScanJpaRepository extends JpaRepository<ScanEntity, UUID> {
}
