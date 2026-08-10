package dev.siteprobe.api.targetsecurity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TargetUrlPolicyTests {

	private static final Clock CLOCK = Clock.fixed(
			Instant.parse("2026-08-03T16:00:00Z"),
			ZoneOffset.UTC);

	@Test
	void normalizesSchemeHostDefaultPortPathAndFragment() {
		TargetUrlPolicy policy = policy(assertingResolver(
				"example.com",
				"93.184.216.34"));

		ValidatedTarget target = policy.validate(
				"HTTPS://Example.COM.:443/a/../b?q=1#not-sent");

		assertThat(target.normalizedUri().toString())
			.isEqualTo("https://example.com/b?q=1");
		assertThat(target.asciiHost()).isEqualTo("example.com");
		assertThat(target.resolvedAt()).isEqualTo(CLOCK.instant());
	}

	@Test
	void normalizesCrawlIdentityWithoutResolvingDns() {
		AtomicInteger resolutions = new AtomicInteger();
		TargetUrlPolicy policy = policy(host -> {
			resolutions.incrementAndGet();
			throw new AssertionError("Identity normalization must not resolve DNS.");
		});

		var normalized = policy.normalizeForIdentity(
				"HTTPS://Example.COM.:443/a/../b?q=1#section");

		assertThat(normalized.toString()).isEqualTo("https://example.com/b?q=1");
		assertThat(resolutions).hasValue(0);
	}

	@Test
	void addsTheRootPathWhenItIsMissing() {
		ValidatedTarget target = policy(resolver("93.184.216.34"))
			.validate("https://example.com");

		assertThat(target.normalizedUri().toString()).isEqualTo("https://example.com/");
	}

	@Test
	void convertsInternationalizedHostNamesToAscii() {
		TargetUrlPolicy policy = policy(assertingResolver(
				"xn--mnich-kva.example",
				"93.184.216.34"));

		ValidatedTarget target = policy.validate("https://münich.example/");

		assertThat(target.asciiHost()).isEqualTo("xn--mnich-kva.example");
		assertThat(target.normalizedUri().toString())
			.isEqualTo("https://xn--mnich-kva.example/");
	}

	@Test
	void preservesAnAllowedNonDefaultPort() {
		ValidatedTarget target = policy(resolver("93.184.216.34"))
			.validate("http://example.com:443/health");

		assertThat(target.normalizedUri().toString())
			.isEqualTo("http://example.com:443/health");
	}

	@Test
	void acceptsPublicIpv4AndIpv6Addresses() {
		ValidatedTarget ipv4 = policy(resolver("1.1.1.1"))
			.validate("https://one.example/");
		ValidatedTarget ipv6 = policy(resolver("2606:4700:4700::1111"))
			.validate("https://[2606:4700:4700::1111]/dns-query");

		assertThat(ipv4.resolvedAddresses()).hasSize(1);
		assertThat(ipv6.normalizedUri().toString())
			.isEqualTo("https://[2606:4700:4700::1111]/dns-query");
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"0.0.0.1",
			"10.0.0.1",
			"100.64.0.1",
			"127.0.0.1",
			"169.254.1.1",
			"172.16.0.1",
			"192.0.0.1",
			"192.0.2.1",
			"192.88.99.1",
			"192.168.1.1",
			"198.18.0.1",
			"198.51.100.1",
			"203.0.113.1",
			"224.0.0.1",
			"240.0.0.1",
			"255.255.255.255"
	})
	void rejectsNonPublicIpv4Ranges(String address) {
		assertRejected(
				policy(resolver(address)),
				"https://target.example/",
				TargetPolicyErrorCode.TARGET_NOT_PUBLIC);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"::",
			"::1",
			"::ffff:127.0.0.1",
			"64:ff9b::7f00:1",
			"64:ff9b:1::1",
			"100::1",
			"2001::1",
			"2001:db8::1",
			"2002::1",
			"3fff::1",
			"fc00::1",
			"fe80::1",
			"fec0::1",
			"ff02::1"
	})
	void rejectsNonPublicIpv6Ranges(String address) {
		assertRejected(
				policy(resolver(address)),
				"https://target.example/",
				TargetPolicyErrorCode.TARGET_NOT_PUBLIC);
	}

	@Test
	void rejectsTheWholeDnsAnswerWhenOneAddressIsPrivate() {
		TargetUrlPolicy policy = policy(resolver("93.184.216.34", "127.0.0.1"));

		assertRejected(
				policy,
				"https://rebind.example/",
				TargetPolicyErrorCode.TARGET_NOT_PUBLIC);
	}

	@Test
	void removesDuplicateDnsAnswersWithoutChangingOrder() {
		TargetUrlPolicy policy = policy(resolver(
				"93.184.216.34",
				"1.1.1.1",
				"93.184.216.34"));

		ValidatedTarget target = policy.validate("https://target.example/");

		assertThat(target.resolvedAddresses())
			.extracting(InetAddress::getHostAddress)
			.containsExactly("93.184.216.34", "1.1.1.1");
	}

	@Test
	void resolvesRelativeRedirectsAndRunsDnsValidationAgain() {
		AtomicInteger resolutions = new AtomicInteger();
		TargetUrlPolicy policy = policy(host -> {
			resolutions.incrementAndGet();
			return toAddresses("93.184.216.34");
		});
		ValidatedTarget initial = policy.validate("https://example.com/start");

		ValidatedTarget redirected = policy.validateRedirect(initial, "../next?source=redirect");

		assertThat(redirected.normalizedUri().toString())
			.isEqualTo("https://example.com/next?source=redirect");
		assertThat(resolutions).hasValue(2);
	}

	@Test
	void rejectsRedirectsThatResolveToPrivateAddresses() {
		TargetUrlPolicy policy = policy(host -> switch (host) {
			case "public.example" -> toAddresses("93.184.216.34");
			case "internal.example" -> toAddresses("127.0.0.1");
			default -> throw new UnknownHostException(host);
		});
		ValidatedTarget initial = policy.validate("https://public.example/");

		assertThatThrownBy(() -> policy.validateRedirect(
				initial,
				"//internal.example/admin"))
			.isInstanceOfSatisfying(
					TargetPolicyException.class,
					error -> assertThat(error.code())
						.isEqualTo(TargetPolicyErrorCode.TARGET_NOT_PUBLIC));
	}

	@Test
	void rejectsMalformedRedirectLocations() {
		TargetUrlPolicy policy = policy(resolver("93.184.216.34"));
		ValidatedTarget initial = policy.validate("https://example.com/");

		assertThatThrownBy(() -> policy.validateRedirect(initial, "https://bad host/"))
			.isInstanceOfSatisfying(
					TargetPolicyException.class,
					error -> assertThat(error.code())
						.isEqualTo(TargetPolicyErrorCode.TARGET_URL_INVALID));
	}

	@Test
	void returnsAStableCodeWhenDnsCannotResolveTheHost() {
		TargetUrlPolicy policy = policy(host -> {
			throw new UnknownHostException("fixture");
		});

		assertRejected(
				policy,
				"https://missing.example/",
				TargetPolicyErrorCode.TARGET_DNS_UNRESOLVED);
	}

	@Test
	void rejectsAnEmptyDnsAnswer() {
		assertRejected(
				policy(host -> List.of()),
				"https://empty.example/",
				TargetPolicyErrorCode.TARGET_DNS_UNRESOLVED);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"ftp://example.com/file",
			"file:///etc/passwd",
			"mailto:security@example.com"
	})
	void rejectsUnsupportedSchemes(String url) {
		assertRejected(
				policy(resolver("93.184.216.34")),
				url,
				TargetPolicyErrorCode.TARGET_SCHEME_UNSUPPORTED);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"",
			"   ",
			"example.com",
			"https://exa mple.com/",
			"https://example.com:invalid/"
	})
	void rejectsMalformedUrls(String url) {
		assertRejected(
				policy(resolver("93.184.216.34")),
				url,
				TargetPolicyErrorCode.TARGET_URL_INVALID);
	}

	@Test
	void rejectsUrlsWithoutAHost() {
		assertRejected(
				policy(resolver("93.184.216.34")),
				"https:/only-a-path",
				TargetPolicyErrorCode.TARGET_HOST_MISSING);
	}

	@Test
	void rejectsUserInfo() {
		assertRejected(
				policy(resolver("93.184.216.34")),
				"https://user:password@example.com/",
				TargetPolicyErrorCode.TARGET_USERINFO_NOT_ALLOWED);
	}

	@Test
	void rejectsPortsOutsideTheConfiguredAllowList() {
		assertRejected(
				policy(resolver("93.184.216.34")),
				"https://example.com:8080/",
				TargetPolicyErrorCode.TARGET_PORT_NOT_ALLOWED);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"https://example.com../",
			"https://%31%32%37.0.0.1/",
			"https://[fe80::1%25en0]/"
	})
	void rejectsAmbiguousOrScopedHosts(String url) {
		assertThatThrownBy(() -> policy(resolver("93.184.216.34")).validate(url))
			.isInstanceOf(TargetPolicyException.class)
			.satisfies(error -> assertThat(((TargetPolicyException) error).code())
				.isIn(
						TargetPolicyErrorCode.TARGET_URL_INVALID,
						TargetPolicyErrorCode.TARGET_HOST_MISSING));
	}

	private static TargetUrlPolicy policy(DnsResolver resolver) {
		return new TargetUrlPolicy(Set.of(80, 443), resolver, CLOCK);
	}

	private static DnsResolver resolver(String... addresses) {
		return host -> toAddresses(addresses);
	}

	private static DnsResolver assertingResolver(String expectedHost, String... addresses) {
		return host -> {
			assertThat(host).isEqualTo(expectedHost);
			return toAddresses(addresses);
		};
	}

	private static List<InetAddress> toAddresses(String... addresses) throws UnknownHostException {
		return Arrays.stream(addresses)
			.map(TargetUrlPolicyTests::toAddress)
			.toList();
	}

	private static InetAddress toAddress(String address) {
		try {
			return InetAddress.getByName(address);
		}
		catch (UnknownHostException exception) {
			throw new IllegalArgumentException("Invalid test address " + address, exception);
		}
	}

	private static void assertRejected(
			TargetUrlPolicy policy,
			String url,
			TargetPolicyErrorCode expectedCode) {
		assertThatThrownBy(() -> policy.validate(url))
			.isInstanceOfSatisfying(
					TargetPolicyException.class,
					error -> assertThat(error.code()).isEqualTo(expectedCode));
	}
}
