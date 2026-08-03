package dev.siteprobe.api.artifacts;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;

/**
 * Provider-neutral, immutable artifact storage port. Implementations must reject
 * overwrites for an existing object key.
 */
public interface ArtifactStore {

	ArtifactReference write(ArtifactWriteRequest request, InputStream content) throws IOException;

	Optional<ArtifactReference> find(ArtifactId artifactId);

	InputStream read(ArtifactId artifactId) throws IOException;

	URI createSignedReadUrl(ArtifactId artifactId, Duration validity);
}
