package dev.siteprobe.api.httpfetch;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

final class PinnedDnsResolver implements org.apache.hc.client5.http.DnsResolver {

	private final String asciiHost;
	private final InetAddress[] approvedAddresses;

	PinnedDnsResolver(String asciiHost, List<InetAddress> approvedAddresses) {
		this.asciiHost = normalize(asciiHost);
		this.approvedAddresses = List.copyOf(approvedAddresses).toArray(InetAddress[]::new);
		if (this.approvedAddresses.length == 0) {
			throw new IllegalArgumentException("approvedAddresses must not be empty");
		}
	}

	@Override
	public InetAddress[] resolve(String host) throws UnknownHostException {
		assertApprovedHost(host);
		return approvedAddresses.clone();
	}

	@Override
	public String resolveCanonicalHostname(String host) throws UnknownHostException {
		assertApprovedHost(host);
		return asciiHost;
	}

	private void assertApprovedHost(String host) throws UnknownHostException {
		if (!asciiHost.equals(normalize(host))) {
			throw new UnknownHostException("Host is outside the approved DNS pin.");
		}
	}

	private static String normalize(String host) {
		Objects.requireNonNull(host, "host must not be null");
		String normalized = host.endsWith(".")
				? host.substring(0, host.length() - 1)
				: host;
		return normalized.toLowerCase(Locale.ROOT);
	}
}
