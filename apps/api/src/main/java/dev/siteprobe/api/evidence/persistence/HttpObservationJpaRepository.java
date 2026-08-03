package dev.siteprobe.api.evidence.persistence;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface HttpObservationJpaRepository extends JpaRepository<HttpObservationEntity, UUID> {
}
