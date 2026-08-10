package dev.siteprobe.api.httpfetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;

import org.junit.jupiter.api.Test;

import dev.siteprobe.api.configuration.SiteProbeProperties;
import dev.siteprobe.api.observations.http.ObservedHttpHeader;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.targetsecurity.DnsResolver;
import dev.siteprobe.api.targetsecurity.TargetPolicyErrorCode;
import dev.siteprobe.api.targetsecurity.TargetPolicyException;
import dev.siteprobe.api.targetsecurity.TargetUrlPolicy;

class SecureHttpFetcherTests {

	private static final ScanId SCAN_ID = ScanId.create();
	private static final InetAddress PUBLIC_ADDRESS = address("93.184.216.34");

	@Test
	void createsAnEvidenceBackedObservationForTheFinalResponse() {
		QueueTransport transport = new QueueTransport(response(
				200,
				List.of(new TransportHeader(
						"Set-Cookie",
						"session=secret; Path=/; HttpOnly")),
				"hello"));
		SecureHttpFetcher fetcher = fetcher(
				resolver(Map.of("example.com", List.of(PUBLIC_ADDRESS))),
				transport,
				10);

		SecureFetchResult result = fetcher.fetch(SCAN_ID, "https://example.com/");

		assertThat(result.observations()).hasSize(1);
		assertThat(result.finalObservation().statusCode()).isEqualTo(200);
		assertThat(result.finalObservation().body())
			.isEqualTo("hello".getBytes(StandardCharsets.UTF_8));
		assertThat(result.finalObservation().bodySha256()).hasSize(64);
		assertThat(result.finalObservation().headers())
			.containsExactly(new ObservedHttpHeader(
					"Set-Cookie",
					"session=<redacted>; Path=/; HttpOnly",
					true));
	}

	@Test
	void exposesTlsEvidenceAlongsideTheHttpObservation() {
		QueueTransport transport = new QueueTransport(tlsResponse(200, List.of(), "secure"));
		SecureHttpFetcher fetcher = fetcher(
				resolver(Map.of("example.com", List.of(PUBLIC_ADDRESS))),
				transport,
				10);

		SecureFetchResult result = fetcher.fetch(SCAN_ID, "https://example.com/");

		assertThat(result.observations()).hasSize(1);
		assertThat(result.tlsObservations()).hasSize(1);
		assertThat(result.tlsObservations().getFirst().hopIndex()).isZero();
		assertThat(result.tlsObservations().getFirst().protocol()).isEqualTo("TLSv1.3");
		assertThat(result.tlsObservations().getFirst().certificateChain()).hasSize(1);
	}

	@Test
	void followsRedirectsManuallyAndRedactsLocationQueriesInEvidence() {
		QueueTransport transport = new QueueTransport(
				response(
						302,
						List.of(new TransportHeader(
								"Location",
								"https://final.example/report?token=secret&id=42#fragment")),
						"redirect"),
				response(200, List.of(), "done"));
		SecureHttpFetcher fetcher = fetcher(
				resolver(Map.of(
						"start.example", List.of(PUBLIC_ADDRESS),
						"final.example", List.of(address("1.1.1.1")))),
				transport,
				10);

		SecureFetchResult result = fetcher.fetch(SCAN_ID, "https://start.example/");

		assertThat(result.observations()).hasSize(2);
		assertThat(result.finalTarget().normalizedUri().toString())
			.isEqualTo("https://final.example/report?token=secret&id=42");
		assertThat(result.observations().getFirst().headers().getFirst())
			.isEqualTo(new ObservedHttpHeader(
					"Location",
					"https://final.example/report?token=<redacted>&id=<redacted>",
					true));
		assertThat(transport.requestedUrls())
			.containsExactly(
					"https://start.example/",
					"https://final.example/report?token=secret&id=42");
	}

	@Test
	void preservesPartialEvidenceWhenARedirectIsRejected() {
		QueueTransport transport = new QueueTransport(response(
				302,
				List.of(new TransportHeader("Location", "http://internal.example/admin")),
				"redirect"));
		SecureHttpFetcher fetcher = fetcher(
				resolver(Map.of(
						"public.example", List.of(PUBLIC_ADDRESS),
						"internal.example", List.of(address("127.0.0.1")))),
				transport,
				10);

		assertThatThrownBy(() -> fetcher.fetch(SCAN_ID, "https://public.example/"))
			.isInstanceOfSatisfying(SecureFetchException.class, error -> {
				assertThat(error.code()).isEqualTo(SecureFetchErrorCode.REDIRECT_REJECTED);
				assertThat(error.partialObservations()).hasSize(1);
				assertThat(error.getCause())
					.isInstanceOfSatisfying(
							TargetPolicyException.class,
							cause -> assertThat(cause.code())
								.isEqualTo(TargetPolicyErrorCode.TARGET_NOT_PUBLIC));
			});
		assertThat(transport.requestedUrls()).containsExactly("https://public.example/");
	}

	@Test
	void detectsRedirectLoopsBeforeRepeatingARequest() {
		QueueTransport transport = new QueueTransport(
				response(302, List.of(new TransportHeader("Location", "/b")), ""),
				response(302, List.of(new TransportHeader("Location", "/a")), ""));
		SecureHttpFetcher fetcher = fetcher(
				resolver(Map.of("loop.example", List.of(PUBLIC_ADDRESS))),
				transport,
				10);

		assertThatThrownBy(() -> fetcher.fetch(SCAN_ID, "https://loop.example/a"))
			.isInstanceOfSatisfying(
					SecureFetchException.class,
					error -> {
						assertThat(error.code()).isEqualTo(SecureFetchErrorCode.REDIRECT_LOOP);
						assertThat(error.partialObservations()).hasSize(2);
					});
		assertThat(transport.requestedUrls())
			.containsExactly("https://loop.example/a", "https://loop.example/b");
	}

	@Test
	void stopsWhenTheRedirectBudgetIsExhausted() {
		QueueTransport transport = new QueueTransport(
				response(302, List.of(new TransportHeader("Location", "/b")), ""),
				response(302, List.of(new TransportHeader("Location", "/c")), ""));
		SecureHttpFetcher fetcher = fetcher(
				resolver(Map.of("budget.example", List.of(PUBLIC_ADDRESS))),
				transport,
				1);

		assertThatThrownBy(() -> fetcher.fetch(SCAN_ID, "https://budget.example/a"))
			.isInstanceOfSatisfying(
					SecureFetchException.class,
					error -> {
						assertThat(error.code())
							.isEqualTo(SecureFetchErrorCode.REDIRECT_LIMIT_REACHED);
						assertThat(error.partialObservations()).hasSize(2);
					});
	}

	@Test
	void treatsARedirectWithoutLocationAsATerminalResponse() {
		QueueTransport transport = new QueueTransport(response(302, List.of(), ""));
		SecureHttpFetcher fetcher = fetcher(
				resolver(Map.of("example.com", List.of(PUBLIC_ADDRESS))),
				transport,
				10);

		SecureFetchResult result = fetcher.fetch(SCAN_ID, "https://example.com/");

		assertThat(result.finalObservation().statusCode()).isEqualTo(302);
		assertThat(result.observations()).hasSize(1);
	}

	@Test
	void wrapsTransportFailuresAndKeepsPreviousHops() {
		QueueTransport transport = new QueueTransport(
				tlsResponse(302, List.of(new TransportHeader("Location", "/next")), ""));
		transport.failWhenEmpty = true;
		SecureHttpFetcher fetcher = fetcher(
				resolver(Map.of("example.com", List.of(PUBLIC_ADDRESS))),
				transport,
				10);

		assertThatThrownBy(() -> fetcher.fetch(SCAN_ID, "https://example.com/"))
			.isInstanceOfSatisfying(
					SecureFetchException.class,
					error -> {
						assertThat(error.code())
							.isEqualTo(SecureFetchErrorCode.TRANSPORT_FAILURE);
						assertThat(error.partialObservations()).hasSize(1);
						assertThat(error.partialTlsObservations()).hasSize(1);
						assertThat(error.getCause()).isInstanceOf(HttpTransportException.class);
					});
	}

	@Test
	void appliesTheTargetGuardBeforeFollowingARedirect() {
		QueueTransport transport = new QueueTransport(
				response(302, List.of(new TransportHeader("Location", "/private")), ""));
		SecureHttpFetcher fetcher = fetcher(
				resolver(Map.of("example.com", List.of(PUBLIC_ADDRESS))),
				transport,
				10);

		assertThatThrownBy(() -> fetcher.fetch(
				SCAN_ID,
				"https://example.com/public",
				FetchPurpose.PAGE,
				target -> {
					if (target.normalizedUri().getPath().equals("/private")) {
						throw new FetchTargetRejectedException(
								"TEST_POLICY", target.normalizedUri(), "The target is not allowed.");
					}
				}))
			.isInstanceOfSatisfying(SecureFetchException.class, error -> {
				assertThat(error.code()).isEqualTo(SecureFetchErrorCode.CRAWL_POLICY_REJECTED);
				assertThat(error.partialObservations()).hasSize(1);
				assertThat(error.getCause()).isInstanceOf(FetchTargetRejectedException.class);
			});
		assertThat(transport.requestedUrls()).containsExactly("https://example.com/public");
	}

	private static SecureHttpFetcher fetcher(
			DnsResolver resolver,
			HttpTransport transport,
			int maxRedirects) {
		TargetUrlPolicy policy = new TargetUrlPolicy(properties(), resolver);
		return new SecureHttpFetcher(policy, transport, maxRedirects);
	}

	private static SiteProbeProperties properties() {
		return new SiteProbeProperties(
				URI.create("http://localhost:3000"),
				"1.0.0",
				new SiteProbeProperties.Scan(100, 5, Duration.ofMinutes(20)),
				new SiteProbeProperties.Fetch(
						Duration.ofSeconds(5),
						Duration.ofSeconds(20),
						10_485_760,
						Set.of(80, 443),
						10,
						"SiteProbe-Test/1.0"),
				new SiteProbeProperties.Browser(
						10,
						Duration.ofSeconds(30),
						Duration.ofSeconds(60)),
				new SiteProbeProperties.Lighthouse(5),
				new SiteProbeProperties.Retention(30, 14));
	}

	private static DnsResolver resolver(Map<String, List<InetAddress>> answers) {
		return host -> {
			List<InetAddress> result = answers.get(host);
			if (result == null) {
				throw new UnknownHostException(host);
			}
			return result;
		};
	}

	private static HttpTransportResponse response(
			int status,
			List<TransportHeader> headers,
			String body) {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		return new HttpTransportResponse(
				status,
				"",
				"HTTP/1.1",
				headers,
				bytes,
				false,
				bytes.length,
				PUBLIC_ADDRESS,
				443,
				Instant.parse("2026-08-03T16:00:00Z"),
				Duration.ofMillis(5));
	}

	private static HttpTransportResponse tlsResponse(
			int status,
			List<TransportHeader> headers,
			String body) {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		return new HttpTransportResponse(
				status,
				"",
				"HTTP/1.1",
				headers,
				bytes,
				false,
				bytes.length,
				PUBLIC_ADDRESS,
				443,
				Instant.parse("2027-01-15T12:00:00Z"),
				Duration.ofMillis(5),
				Optional.of(new TransportTlsSession(
						"TLSv1.3",
						"TLS_AES_128_GCM_SHA256",
						"example.com",
						443,
						true,
						List.of(TlsTestMaterial.certificate()))));
	}

	private static InetAddress address(String value) {
		try {
			return InetAddress.getByName(value);
		}
		catch (UnknownHostException exception) {
			throw new IllegalArgumentException(exception);
		}
	}

	private static final class QueueTransport implements HttpTransport {

		private final Queue<HttpTransportResponse> responses;
		private final java.util.ArrayList<String> requestedUrls = new java.util.ArrayList<>();
		private boolean failWhenEmpty;

		private QueueTransport(HttpTransportResponse... responses) {
			this.responses = new ArrayDeque<>(List.of(responses));
		}

		@Override
		public HttpTransportResponse execute(
				dev.siteprobe.api.targetsecurity.ValidatedTarget target) {
			requestedUrls.add(target.normalizedUri().toString());
			HttpTransportResponse response = responses.poll();
			if (response == null && failWhenEmpty) {
				throw new HttpTransportException(
						HttpTransportErrorCode.IO_FAILURE,
						"fixture failure");
			}
			if (response == null) {
				throw new AssertionError("No fixture response configured");
			}
			return response;
		}

		private List<String> requestedUrls() {
			return List.copyOf(requestedUrls);
		}
	}
}
