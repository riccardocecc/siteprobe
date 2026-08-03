package dev.siteprobe.api.observations;

import java.time.Instant;
import java.util.UUID;

import dev.siteprobe.api.scan.domain.ScanId;

/**
 * Immutable evidence captured by an analyzer. Observations are facts and must
 * never contain scoring or user-facing rule conclusions.
 */
public interface Observation {

	UUID observationId();

	ScanId scanId();

	ObservationType type();

	Instant observedAt();
}
