package dev.siteprobe.api.httpfetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

import org.junit.jupiter.api.Test;

import dev.siteprobe.api.observations.ObservationType;
import dev.siteprobe.api.observations.tls.ObservedTlsCertificate;
import dev.siteprobe.api.observations.tls.TlsObservation;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.targetsecurity.ValidatedTarget;

class PinnedHttpTransportTlsTests {

	private static final Clock CLOCK = Clock.fixed(
			Instant.parse("2027-01-15T12:00:00Z"),
			ZoneOffset.UTC);

	@Test
	void capturesTheVerifiedTlsSessionAndDetailedCertificateEvidence() throws Exception {
		try (OneShotTlsServer server = new OneShotTlsServer()) {
			ValidatedTarget target = target("pinned.test", server.port());
			HttpTransportResponse response = transport(TlsTestMaterial.clientContext())
				.execute(target);

			TransportTlsSession session = response.tlsSession().orElseThrow();
			assertThat(session.protocol()).isIn("TLSv1.2", "TLSv1.3");
			assertThat(session.cipherSuite()).startsWith("TLS_");
			assertThat(session.peerHost()).isEqualTo("pinned.test");
			assertThat(session.peerPort()).isEqualTo(server.port());
			assertThat(session.sessionValid()).isTrue();
			assertThat(session.peerCertificateChain()).hasSize(1);

			TlsObservation observation = TlsObservationFactory.create(
					ScanId.create(),
					0,
					target,
					response).orElseThrow();
			assertThat(observation.type()).isEqualTo(ObservationType.TLS);
			assertThat(observation.trustValidated()).isTrue();
			assertThat(observation.hostnameVerified()).isTrue();
			assertThat(observation.certificateChain()).hasSize(1);

			ObservedTlsCertificate certificate = observation.certificateChain().getFirst();
			assertThat(certificate.subjectDistinguishedName()).contains("CN=pinned.test");
			assertThat(certificate.issuerDistinguishedName()).contains("CN=pinned.test");
			assertThat(certificate.fingerprintSha256()).matches("[0-9a-f]{64}");
			assertThat(certificate.signatureAlgorithm()).containsIgnoringCase("SHA256");
			assertThat(certificate.publicKeyAlgorithm()).isEqualTo("RSA");
			assertThat(certificate.validAtObservationTime()).isTrue();
			assertThat(certificate.certificateAuthority()).isFalse();
			assertThat(certificate.dnsSubjectAlternativeNames())
				.containsExactly("pinned.test", "www.pinned.test");
			assertThat(certificate.ipSubjectAlternativeNames()).containsExactly("127.0.0.1");
			assertThat(certificate.keyUsage())
				.containsExactly("DIGITAL_SIGNATURE", "KEY_ENCIPHERMENT");
			assertThat(certificate.extendedKeyUsageOids()).contains("1.3.6.1.5.5.7.3.1");
			assertThat(server.request().get(5, TimeUnit.SECONDS))
				.contains("Host: pinned.test:" + server.port());
		}
	}

	@Test
	void rejectsAnUntrustedCertificateWithTheStableTlsError() throws Exception {
		try (OneShotTlsServer server = new OneShotTlsServer()) {
			PinnedHttpTransport transport = new PinnedHttpTransport(
					Duration.ofSeconds(2),
					Duration.ofSeconds(2),
					1024,
					"SiteProbe-Test/1.0",
					CLOCK);

			assertThatThrownBy(() -> transport.execute(target("pinned.test", server.port())))
				.isInstanceOfSatisfying(
						HttpTransportException.class,
						error -> assertThat(error.code())
							.isEqualTo(HttpTransportErrorCode.TLS_FAILURE));
		}
	}

	@Test
	void rejectsAHostnameMismatchEvenWhenTheCertificateIsTrusted() throws Exception {
		try (OneShotTlsServer server = new OneShotTlsServer()) {
			assertThatThrownBy(() -> transport(TlsTestMaterial.clientContext())
					.execute(target("different.test", server.port())))
				.isInstanceOfSatisfying(
						HttpTransportException.class,
						error -> assertThat(error.code())
							.isEqualTo(HttpTransportErrorCode.TLS_FAILURE));
		}
	}

	private static PinnedHttpTransport transport(SSLContext sslContext) {
		return new PinnedHttpTransport(
				Duration.ofSeconds(2),
				Duration.ofSeconds(2),
				1024,
				"SiteProbe-Test/1.0",
				CLOCK,
				sslContext);
	}

	private static ValidatedTarget target(String host, int port) {
		URI uri = URI.create("https://" + host + ":" + port + "/");
		return new ValidatedTarget(
				uri,
				uri,
				host,
				List.of(InetAddress.getLoopbackAddress()),
				CLOCK.instant());
	}

	private static final class OneShotTlsServer implements AutoCloseable {

		private final SSLServerSocket serverSocket;
		private final CompletableFuture<String> request = new CompletableFuture<>();
		private final Thread serverThread;

		private OneShotTlsServer() throws IOException {
			this.serverSocket = (SSLServerSocket) TlsTestMaterial.serverContext()
				.getServerSocketFactory()
				.createServerSocket(0, 1, InetAddress.getLoopbackAddress());
			this.serverSocket.setEnabledProtocols(new String[] {"TLSv1.3", "TLSv1.2"});
			this.serverThread = Thread.startVirtualThread(this::serve);
		}

		private void serve() {
			try (SSLSocket socket = (SSLSocket) serverSocket.accept()) {
				BufferedReader reader = new BufferedReader(new InputStreamReader(
						socket.getInputStream(),
						StandardCharsets.US_ASCII));
				StringBuilder received = new StringBuilder();
				String line;
				while ((line = reader.readLine()) != null && !line.isEmpty()) {
					received.append(line).append("\n");
				}
				request.complete(received.toString());

				byte[] body = "secure".getBytes(StandardCharsets.UTF_8);
				String head = "HTTP/1.1 200 OK\r\n"
						+ "Content-Length: " + body.length + "\r\n"
						+ "Connection: close\r\n\r\n";
				socket.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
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

		@Override
		public void close() throws Exception {
			serverSocket.close();
			serverThread.join(Duration.ofSeconds(5));
			if (serverThread.isAlive()) {
				throw new IllegalStateException("Fixture TLS server did not stop");
			}
		}
	}
}
