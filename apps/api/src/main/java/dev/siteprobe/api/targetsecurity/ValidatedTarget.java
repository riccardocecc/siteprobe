package dev.siteprobe.api.targetsecurity;

import java.net.InetAddress;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Result of one policy decision. Fetch implementations must connect only to one
 * of the returned addresses while retaining the normalized host for HTTP Host and
 * TLS SNI verification. Resolving the host again outside the policy would reopen a
 * DNS-rebinding window.
 */
public record ValidatedTarget(
		URI requestedUri,
		URI normalizedUri,
		String asciiHost,
		List<InetAddress> resolvedAddresses,
		Instant resolvedAt) {

	public ValidatedTarget {
		Objects.requireNonNull(requestedUri, "requestedUri must not be null");
		Objects.requireNonNull(normalizedUri, "normalizedUri must not be null");
		Objects.requireNonNull(asciiHost, "asciiHost must not be null");
		resolvedAddresses = List.copyOf(resolvedAddresses);
		if (resolvedAddresses.isEmpty()) {
			throw new IllegalArgumentException("resolvedAddresses must not be empty");
		}
		Objects.requireNonNull(resolvedAt, "resolvedAt must not be null");
	}
}
