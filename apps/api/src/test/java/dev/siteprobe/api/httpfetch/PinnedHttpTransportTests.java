package dev.siteprobe.api.httpfetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import dev.siteprobe.api.targetsecurity.ValidatedTarget;

class PinnedHttpTransportTests {

	private static final Clock CLOCK = Clock.fixed(
			Instant.parse("2026-08-03T16:00:00Z"),
			ZoneOffset.UTC);

	@Test
	void connectsToThePinnedAddressWhilePreservingTheOriginalHost() throws Exception {
		try (OneShotServer server = new OneShotServer(
				200, List.of("Content-Type: text/html"), "hello")) {
			PinnedHttpTransport transport = transport(1024);

			HttpTransportResponse response = transport.execute(target(server.port()));

			assertThat(response.statusCode()).isEqualTo(200);
			assertThat(response.body()).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));
			assertThat(response.remoteAddress().isLoopbackAddress()).isTrue();
			assertThat(response.tlsSession()).isEmpty();
			assertThat(server.request().get(5, TimeUnit.SECONDS))
				.contains("Host: pinned.test:" + server.port())
				.contains("User-Agent: SiteProbe-Test/1.0");
		}
	}

	@Test
	void neverFollowsRedirectsInsideTheTransport() throws Exception {
		try (OneShotServer server = new OneShotServer(
				302,
				List.of("Location: /next"),
				"redirect")) {
			HttpTransportResponse response = transport(1024).execute(target(server.port()));

			assertThat(response.statusCode()).isEqualTo(302);
			assertThat(response.firstHeader("Location")).contains("/next");
			assertThat(server.acceptedConnections()).isEqualTo(1);
		}
	}

	@Test
	void truncatesBodiesAtTheConfiguredLimit() throws Exception {
		try (OneShotServer server = new OneShotServer(
				200, List.of("Content-Type: text/html"), "abcdefghij")) {
			HttpTransportResponse response = transport(5).execute(target(server.port()));

			assertThat(response.body()).isEqualTo("abcde".getBytes(StandardCharsets.UTF_8));
			assertThat(response.bodyTruncated()).isTrue();
			assertThat(response.declaredContentLength()).isEqualTo(10);
		}
	}

	@Test
	void capturesOnlyMetadataForNonHtmlPageResponses() throws Exception {
		try (OneShotServer server = new OneShotServer(
				200,
				List.of("Content-Type: application/pdf"),
				"binary-payload")) {
			HttpTransportResponse response = transport(1024).execute(target(server.port()));

			assertThat(response.body()).isEmpty();
			assertThat(response.bodyTruncated()).isTrue();
			assertThat(response.declaredContentLength()).isEqualTo(14);
		}
	}

	@Test
	void capturesXmlForSitemapFetches() throws Exception {
		try (OneShotServer server = new OneShotServer(
				200,
				List.of("Content-Type: application/xml"),
				"<urlset/>")) {
			HttpTransportResponse response = transport(1024)
				.execute(target(server.port()), FetchPurpose.SITEMAP);

			assertThat(response.body()).isEqualTo("<urlset/>".getBytes(StandardCharsets.UTF_8));
			assertThat(response.bodyTruncated()).isFalse();
			assertThat(server.request().get(5, TimeUnit.SECONDS))
				.contains("Accept: application/xml,text/xml,application/gzip");
		}
	}

	@Test
	void mapsResponseTimeoutsToAStableErrorCode() throws Exception {
		try (OneShotServer server = new OneShotServer(
				200,
				List.of(),
				"late",
				Duration.ofMillis(300))) {
			assertThatThrownBy(() -> transport(1024, Duration.ofMillis(50))
					.execute(target(server.port())))
				.isInstanceOfSatisfying(
						HttpTransportException.class,
						error -> assertThat(error.code())
							.isEqualTo(HttpTransportErrorCode.RESPONSE_TIMEOUT));
		}
	}

	@Test
	void resolverRejectsHostsOutsideThePin() {
		PinnedDnsResolver resolver = new PinnedDnsResolver(
				"approved.example",
				List.of(InetAddress.getLoopbackAddress()));

		assertThatThrownBy(() -> resolver.resolve("other.example"))
			.isInstanceOf(UnknownHostException.class);
	}

	private static PinnedHttpTransport transport(long maxBodyBytes) {
		return transport(maxBodyBytes, Duration.ofSeconds(2));
	}

	private static PinnedHttpTransport transport(
			long maxBodyBytes,
			Duration requestTimeout) {
		return new PinnedHttpTransport(
				Duration.ofSeconds(2),
				requestTimeout,
				maxBodyBytes,
				"SiteProbe-Test/1.0",
				CLOCK);
	}

	private static ValidatedTarget target(int port) {
		URI uri = URI.create("http://pinned.test:" + port + "/");
		return new ValidatedTarget(
				uri,
				uri,
				"pinned.test",
				List.of(InetAddress.getLoopbackAddress()),
				CLOCK.instant());
	}

	private static final class OneShotServer implements AutoCloseable {

		private final ServerSocket serverSocket;
		private final CompletableFuture<String> request = new CompletableFuture<>();
		private final Thread serverThread;
		private final int status;
		private final List<String> responseHeaders;
		private final byte[] body;
		private final Duration responseDelay;
		private volatile int acceptedConnections;

		private OneShotServer(int status, List<String> responseHeaders, String body)
				throws IOException {
			this(status, responseHeaders, body, Duration.ZERO);
		}

		private OneShotServer(
				int status,
				List<String> responseHeaders,
				String body,
				Duration responseDelay) throws IOException {
			this.serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
			this.status = status;
			this.responseHeaders = List.copyOf(responseHeaders);
			this.body = body.getBytes(StandardCharsets.UTF_8);
			this.responseDelay = responseDelay;
			this.serverThread = Thread.startVirtualThread(this::serve);
		}

		private void serve() {
			try (Socket socket = serverSocket.accept()) {
				acceptedConnections++;
				BufferedReader reader = new BufferedReader(new InputStreamReader(
						socket.getInputStream(),
						StandardCharsets.US_ASCII));
				StringBuilder received = new StringBuilder();
				String line;
				while ((line = reader.readLine()) != null && !line.isEmpty()) {
					received.append(line).append("\n");
				}
				request.complete(received.toString());
				Thread.sleep(responseDelay);

				String reason = status == 200 ? "OK" : "Found";
				StringBuilder head = new StringBuilder()
					.append("HTTP/1.1 ")
					.append(status)
					.append(' ')
					.append(reason)
					.append("\r\n")
					.append("Content-Length: ")
					.append(body.length)
					.append("\r\n")
					.append("Connection: close\r\n");
				for (String header : responseHeaders) {
					head.append(header).append("\r\n");
				}
				head.append("\r\n");
				socket.getOutputStream().write(head.toString().getBytes(StandardCharsets.US_ASCII));
				socket.getOutputStream().write(body);
				socket.getOutputStream().flush();
			}
			catch (Exception exception) {
				request.completeExceptionally(exception);
			}
		}

		private int port() {
			return serverSocket.getLocalPort();
		}

		private CompletableFuture<String> request() {
			return request;
		}

		private int acceptedConnections() {
			return acceptedConnections;
		}

		@Override
		public void close() throws Exception {
			serverSocket.close();
			serverThread.join(Duration.ofSeconds(5));
			if (serverThread.isAlive()) {
				throw new IllegalStateException("Fixture server did not stop");
			}
		}
	}
}
