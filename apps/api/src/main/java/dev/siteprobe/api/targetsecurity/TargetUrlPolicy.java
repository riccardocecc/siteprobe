package dev.siteprobe.api.targetsecurity;

import java.net.IDN;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import dev.siteprobe.api.configuration.SiteProbeProperties;

@Component
public final class TargetUrlPolicy {

	private static final int MAX_URL_LENGTH = 4096;
	private static final Set<String> ALLOWED_SCHEMES = Set.of("http", "https");

	private final Set<Integer> allowedPorts;
	private final DnsResolver dnsResolver;
	private final Clock clock;

	@Autowired
	public TargetUrlPolicy(SiteProbeProperties properties, DnsResolver dnsResolver) {
		this(properties.fetch().allowedPorts(), dnsResolver, Clock.systemUTC());
	}

	TargetUrlPolicy(Set<Integer> allowedPorts, DnsResolver dnsResolver, Clock clock) {
		this.allowedPorts = Set.copyOf(allowedPorts);
		this.dnsResolver = Objects.requireNonNull(dnsResolver, "dnsResolver must not be null");
		this.clock = Objects.requireNonNull(clock, "clock must not be null");
	}

	public ValidatedTarget validate(String rawUrl) {
		NormalizedTarget target = normalize(rawUrl);
		List<InetAddress> addresses = resolve(target.asciiHost());

		if (addresses.stream().anyMatch(address -> !IpAddressPolicy.isPublic(address))) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_NOT_PUBLIC,
					"The target resolves to a non-public network address.");
		}

		return new ValidatedTarget(
				target.requestedUri(),
				target.normalizedUri(),
				target.asciiHost(),
				addresses,
				clock.instant());
	}

	/**
	 * Applies the same syntactic URL policy used before a fetch without resolving
	 * DNS. The returned URI is suitable as a conservative crawl identity key.
	 */
	public URI normalizeForIdentity(String rawUrl) {
		return normalize(rawUrl).normalizedUri();
	}

	private NormalizedTarget normalize(String rawUrl) {
		URI requestedUri = parse(rawUrl);
		String scheme = normalizeScheme(requestedUri);
		Authority authority = extractAuthority(requestedUri);
		String asciiHost = normalizeHost(authority.host());
		int normalizedPort = normalizePort(scheme, authority.port());
		URI normalizedUri = normalizeUri(requestedUri, scheme, asciiHost, normalizedPort);
		return new NormalizedTarget(requestedUri, normalizedUri, asciiHost);
	}

	/**
	 * Resolves a redirect Location against the previously validated URI and runs
	 * the complete policy, including a fresh DNS lookup, on the resulting target.
	 */
	public ValidatedTarget validateRedirect(ValidatedTarget currentTarget, String rawLocation) {
		Objects.requireNonNull(currentTarget, "currentTarget must not be null");
		if (rawLocation == null || rawLocation.isBlank()) {
			throw invalidUrl();
		}
		try {
			URI resolved = currentTarget.normalizedUri().resolve(new URI(rawLocation));
			return validate(resolved.toString());
		}
		catch (URISyntaxException exception) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_URL_INVALID,
					"The redirect target URL is not valid.",
					exception);
		}
	}

	private static URI parse(String rawUrl) {
		if (rawUrl == null || rawUrl.isBlank() || rawUrl.length() > MAX_URL_LENGTH) {
			throw invalidUrl();
		}
		try {
			URI uri = new URI(rawUrl);
			if (!uri.isAbsolute()) {
				throw invalidUrl();
			}
			return uri;
		}
		catch (URISyntaxException exception) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_URL_INVALID,
					"The target URL is not valid.",
					exception);
		}
	}

	private static String normalizeScheme(URI uri) {
		String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
		if (!ALLOWED_SCHEMES.contains(scheme)) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_SCHEME_UNSUPPORTED,
					"Only HTTP and HTTPS targets are supported.");
		}
		return scheme;
	}

	private static Authority extractAuthority(URI uri) {
		String rawAuthority = uri.getRawAuthority();
		if (rawAuthority == null || rawAuthority.isBlank()) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_HOST_MISSING,
					"The target URL must contain a host.");
		}
		if (uri.getRawUserInfo() != null || rawAuthority.indexOf('@') >= 0) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_USERINFO_NOT_ALLOWED,
					"Credentials in target URLs are not allowed.");
		}

		if (uri.getHost() != null) {
			return new Authority(stripIpv6Brackets(uri.getHost()), uri.getPort());
		}
		return parseNonStandardAuthority(rawAuthority);
	}

	private static Authority parseNonStandardAuthority(String rawAuthority) {
		if (rawAuthority.startsWith("[")) {
			int closingBracket = rawAuthority.indexOf(']');
			if (closingBracket < 0) {
				throw invalidUrl();
			}
			String host = rawAuthority.substring(1, closingBracket);
			String suffix = rawAuthority.substring(closingBracket + 1);
			if (suffix.isEmpty()) {
				return new Authority(host, -1);
			}
			if (!suffix.startsWith(":")) {
				throw invalidUrl();
			}
			return new Authority(host, parsePort(suffix.substring(1)));
		}

		int firstColon = rawAuthority.indexOf(':');
		int lastColon = rawAuthority.lastIndexOf(':');
		if (firstColon != lastColon) {
			throw invalidUrl();
		}
		if (lastColon < 0) {
			return new Authority(rawAuthority, -1);
		}
		return new Authority(
				rawAuthority.substring(0, lastColon),
				parsePort(rawAuthority.substring(lastColon + 1)));
	}

	private static int parsePort(String rawPort) {
		try {
			int port = Integer.parseInt(rawPort);
			if (port < 1 || port > 65535) {
				throw invalidUrl();
			}
			return port;
		}
		catch (NumberFormatException exception) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_URL_INVALID,
					"The target URL contains an invalid port.",
					exception);
		}
	}

	private static String normalizeHost(String host) {
		if (host == null || host.isBlank() || host.indexOf('%') >= 0) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_HOST_MISSING,
					"The target URL must contain a valid host.");
		}

		String withoutRootDot = host.endsWith(".")
				? host.substring(0, host.length() - 1)
				: host;
		if (withoutRootDot.isBlank()) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_HOST_MISSING,
					"The target URL must contain a valid host.");
		}
		if (withoutRootDot.indexOf(':') >= 0) {
			return withoutRootDot.toLowerCase(Locale.ROOT);
		}

		try {
			String asciiHost = IDN.toASCII(withoutRootDot, IDN.USE_STD3_ASCII_RULES)
				.toLowerCase(Locale.ROOT);
			validateDnsName(asciiHost);
			return asciiHost;
		}
		catch (IllegalArgumentException exception) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_HOST_MISSING,
					"The target URL must contain a valid host.",
					exception);
		}
	}

	private static void validateDnsName(String asciiHost) {
		if (asciiHost.length() > 253) {
			throw new IllegalArgumentException("host is too long");
		}
		for (String label : asciiHost.split("\\.", -1)) {
			if (label.isEmpty() || label.length() > 63) {
				throw new IllegalArgumentException("host contains an invalid label");
			}
		}
	}

	private int normalizePort(String scheme, int explicitPort) {
		int effectivePort = explicitPort >= 0
				? explicitPort
				: defaultPort(scheme);
		if (!allowedPorts.contains(effectivePort)) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_PORT_NOT_ALLOWED,
					"The target URL uses a port that is not allowed.");
		}
		return effectivePort == defaultPort(scheme) ? -1 : effectivePort;
	}

	private static int defaultPort(String scheme) {
		return "https".equals(scheme) ? 443 : 80;
	}

	private static URI normalizeUri(URI requested, String scheme, String host, int port) {
		String path = requested.getRawPath();
		if (path == null || path.isEmpty()) {
			path = "/";
		}
		String authorityHost = host.indexOf(':') >= 0 ? "[" + host + "]" : host;
		StringBuilder normalized = new StringBuilder()
			.append(scheme)
			.append("://")
			.append(authorityHost);
		if (port >= 0) {
			normalized.append(':').append(port);
		}
		normalized.append(path);
		if (requested.getRawQuery() != null) {
			normalized.append('?').append(requested.getRawQuery());
		}

		try {
			return clampRootDotSegments(new URI(normalized.toString()).normalize());
		}
		catch (URISyntaxException exception) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_URL_INVALID,
					"The target URL could not be normalized.",
					exception);
		}
	}

	private static URI clampRootDotSegments(URI uri) {
		String path = uri.getRawPath();
		while (path.startsWith("/../") || path.startsWith("/./")) {
			path = path.startsWith("/../")
					? path.substring(3)
					: path.substring(2);
		}
		if ("/..".equals(path) || "/.".equals(path)) {
			path = "/";
		}
		if (path.equals(uri.getRawPath())) {
			return uri;
		}

		StringBuilder rebuilt = new StringBuilder()
			.append(uri.getScheme())
			.append("://")
			.append(uri.getRawAuthority())
			.append(path);
		if (uri.getRawQuery() != null) {
			rebuilt.append('?').append(uri.getRawQuery());
		}
		return URI.create(rebuilt.toString());
	}

	private List<InetAddress> resolve(String asciiHost) {
		try {
			List<InetAddress> addresses = List.copyOf(new LinkedHashSet<>(dnsResolver.resolve(asciiHost)));
			if (addresses.isEmpty()) {
				throw dnsUnresolved();
			}
			return addresses;
		}
		catch (UnknownHostException exception) {
			throw new TargetPolicyException(
					TargetPolicyErrorCode.TARGET_DNS_UNRESOLVED,
					"The target host could not be resolved.",
					exception);
		}
	}

	private static String stripIpv6Brackets(String host) {
		if (host.startsWith("[") && host.endsWith("]")) {
			return host.substring(1, host.length() - 1);
		}
		return host;
	}

	private static TargetPolicyException invalidUrl() {
		return new TargetPolicyException(
				TargetPolicyErrorCode.TARGET_URL_INVALID,
				"The target URL is not valid.");
	}

	private static TargetPolicyException dnsUnresolved() {
		return new TargetPolicyException(
				TargetPolicyErrorCode.TARGET_DNS_UNRESOLVED,
				"The target host could not be resolved.");
	}

	private record Authority(String host, int port) {
	}

	private record NormalizedTarget(URI requestedUri, URI normalizedUri, String asciiHost) {
	}
}
