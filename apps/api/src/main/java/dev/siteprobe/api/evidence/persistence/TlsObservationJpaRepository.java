package dev.siteprobe.api.evidence.persistence;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface TlsObservationJpaRepository extends JpaRepository<TlsObservationEntity, UUID> {
}
