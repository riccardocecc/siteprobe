package dev.siteprobe.api.httpfetch;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;

import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.ssl.ClientTlsStrategyBuilder;
import org.apache.hc.client5.http.ssl.HostnameVerificationPolicy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.EndpointDetails;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.ssl.TLS;
import org.apache.hc.core5.ssl.SSLContexts;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import dev.siteprobe.api.configuration.SiteProbeProperties;
import dev.siteprobe.api.targetsecurity.ValidatedTarget;

@Component
public final class PinnedHttpTransport implements HttpTransport {

	private static final long REDIRECT_BODY_LIMIT = 64 * 1024;
	private static final long ROBOTS_BODY_LIMIT = 512 * 1024;
	private static final long SITEMAP_BODY_LIMIT = 5 * 1024 * 1024;

	private final Duration connectTimeout;
	private final Duration requestTimeout;
	private final long maxBodyBytes;
	private final String userAgent;
	private final Clock clock;
	private final SSLContext sslContext;

	@Autowired
	public PinnedHttpTransport(SiteProbeProperties properties) {
		this(
				properties.fetch().connectTimeout(),
				properties.fetch().requestTimeout(),
				properties.fetch().maxHtmlBytes(),
				properties.fetch().userAgent(),
				Clock.systemUTC(),
				SSLContexts.createSystemDefault());
	}

	PinnedHttpTransport(
			Duration connectTimeout,
			Duration requestTimeout,
			long maxBodyBytes,
			String userAgent,
			Clock clock) {
		this(
				connectTimeout,
				requestTimeout,
				maxBodyBytes,
				userAgent,
				clock,
				SSLContexts.createSystemDefault());
	}

	PinnedHttpTransport(
			Duration connectTimeout,
			Duration requestTimeout,
			long maxBodyBytes,
			String userAgent,
			Clock clock,
			SSLContext sslContext) {
		this.connectTimeout = connectTimeout;
		this.requestTimeout = requestTimeout;
		this.maxBodyBytes = maxBodyBytes;
		this.userAgent = userAgent;
		this.clock = clock;
		this.sslContext = Objects.requireNonNull(sslContext, "sslContext must not be null");
	}

	@Override
	public HttpTransportResponse execute(ValidatedTarget target) {
		return execute(target, FetchPurpose.PAGE);
	}

	@Override
	public HttpTransportResponse execute(ValidatedTarget target, FetchPurpose purpose) {
		PinnedDnsResolver dnsResolver = new PinnedDnsResolver(
				target.asciiHost(),
				target.resolvedAddresses());
		PoolingHttpClientConnectionManager connectionManager = connectionManager(dnsResolver);
		RequestConfig requestConfig = RequestConfig.custom()
			.setRedirectsEnabled(false)
			.setAuthenticationEnabled(false)
			.setProtocolUpgradeEnabled(false)
			.setHardCancellationEnabled(true)
			.setConnectionRequestTimeout(timeout(connectTimeout))
			.setResponseTimeout(timeout(requestTimeout))
			.setContentCompressionEnabled(false)
			.build();

		Instant startedAt = clock.instant();
		long startedNanos = System.nanoTime();
		HttpClientContext context = HttpClientContext.create();
		HttpGet request = new HttpGet(target.normalizedUri());
		request.setHeader("Accept", switch (purpose) {
			case ROBOTS -> "text/plain,text/*;q=0.9,*/*;q=0.1";
			case SITEMAP -> "application/xml,text/xml,application/gzip,application/x-gzip;q=0.9,*/*;q=0.1";
			case PAGE -> "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8";
		});
		request.setHeader("Accept-Encoding", "identity");

		try (CloseableHttpClient client = HttpClients.custom()
				.setConnectionManager(connectionManager)
				.setDefaultRequestConfig(requestConfig)
				.setUserAgent(userAgent)
				.disableRedirectHandling()
				.disableAutomaticRetries()
				.disableCookieManagement()
				.disableAuthCaching()
				.build()) {
			ResponsePayload payload = client.execute(
					request,
					context,
					response -> readResponse(response, context, purpose));
			verifyRemoteAddress(payload.remoteAddress(), target.resolvedAddresses());
			verifyTlsSessionPresent(target, payload.tlsSession());
			return new HttpTransportResponse(
					payload.statusCode(),
					payload.reasonPhrase(),
					payload.protocol(),
					payload.headers(),
					payload.body(),
					payload.bodyTruncated(),
					payload.declaredContentLength(),
					payload.remoteAddress().getAddress(),
					payload.remoteAddress().getPort(),
					startedAt,
					Duration.ofNanos(System.nanoTime() - startedNanos),
					Optional.ofNullable(payload.tlsSession()));
		}
		catch (ConnectTimeoutException exception) {
			throw failure(
					HttpTransportErrorCode.CONNECT_TIMEOUT,
					"The connection timed out.",
					exception);
		}
		catch (SocketTimeoutException exception) {
			throw failure(
					HttpTransportErrorCode.RESPONSE_TIMEOUT,
					"The target did not respond within the configured timeout.",
					exception);
		}
		catch (SSLException exception) {
			throw failure(
					HttpTransportErrorCode.TLS_FAILURE,
					"TLS negotiation or certificate verification failed.",
					exception);
		}
		catch (DnsPinViolationException exception) {
			throw failure(
					HttpTransportErrorCode.DNS_PIN_VIOLATION,
					"The remote endpoint could not be verified against the DNS pin.",
					exception);
		}
		catch (ConnectException exception) {
			throw failure(
					HttpTransportErrorCode.CONNECTION_FAILED,
					"The connection to the target failed.",
					exception);
		}
		catch (IOException exception) {
			throw failure(
					HttpTransportErrorCode.IO_FAILURE,
					"The HTTP exchange failed.",
					exception);
		}
	}

	private PoolingHttpClientConnectionManager connectionManager(PinnedDnsResolver dnsResolver) {
		ConnectionConfig connectionConfig = ConnectionConfig.custom()
			.setConnectTimeout(timeout(connectTimeout))
			.setSocketTimeout(timeout(requestTimeout))
			.setTimeToLive(timeout(requestTimeout))
			.build();
		TlsConfig tlsConfig = TlsConfig.custom()
			.setHandshakeTimeout(timeout(connectTimeout))
			.setSupportedProtocols(TLS.V_1_3, TLS.V_1_2)
			.build();

		return PoolingHttpClientConnectionManagerBuilder.create()
			.setDnsResolver(dnsResolver)
			.setTlsSocketStrategy(ClientTlsStrategyBuilder.create()
					.setSslContext(sslContext)
					.setTlsVersions(TLS.V_1_3, TLS.V_1_2)
					.setHostVerificationPolicy(HostnameVerificationPolicy.BOTH)
					.buildClassic())
			.setDefaultConnectionConfig(connectionConfig)
			.setDefaultTlsConfig(tlsConfig)
			.setMaxConnTotal(1)
			.setMaxConnPerRoute(1)
			.build();
	}

	private ResponsePayload readResponse(
			ClassicHttpResponse response,
			HttpClientContext context,
			FetchPurpose purpose) throws IOException {
		int statusCode = response.getCode();
		long bodyLimit = bodyLimit(response, statusCode, purpose);
		BodyPayload body = readBounded(response.getEntity(), bodyLimit);
		EndpointDetails endpointDetails = context.getEndpointDetails();
		SocketAddress socketAddress = endpointDetails == null
				? null
				: endpointDetails.getRemoteAddress();
		if (!(socketAddress instanceof InetSocketAddress remoteAddress)) {
			throw new DnsPinViolationException("The remote endpoint could not be verified.");
		}

		List<TransportHeader> headers = Arrays.stream(response.getHeaders())
			.map(this::toHeader)
			.toList();
		String protocol = context.getProtocolVersion() == null
				? "UNKNOWN"
				: context.getProtocolVersion().toString();
		long declaredLength = response.getEntity() == null
				? 0
				: response.getEntity().getContentLength();
		TransportTlsSession tlsSession = tlsSession(context, remoteAddress);
		return new ResponsePayload(
				statusCode,
				response.getReasonPhrase(),
				protocol,
				headers,
				body.bytes(),
				body.truncated(),
				declaredLength,
				remoteAddress,
				tlsSession);
	}

	private long bodyLimit(
			ClassicHttpResponse response,
			int statusCode,
			FetchPurpose purpose) {
		if (isRedirect(statusCode)) {
			return Math.min(maxBodyBytes, REDIRECT_BODY_LIMIT);
		}
		if (purpose == FetchPurpose.ROBOTS) {
			return Math.min(maxBodyBytes, ROBOTS_BODY_LIMIT);
		}
		if (purpose == FetchPurpose.SITEMAP) {
			return Math.min(maxBodyBytes, SITEMAP_BODY_LIMIT);
		}
		Header contentType = response.getFirstHeader("Content-Type");
		return contentType != null && isHtml(contentType.getValue()) ? maxBodyBytes : 0;
	}

	private static boolean isHtml(String contentType) {
		String value = contentType.split(";", 2)[0].strip().toLowerCase(java.util.Locale.ROOT);
		return value.equals("text/html") || value.equals("application/xhtml+xml");
	}

	private static TransportTlsSession tlsSession(
			HttpClientContext context,
			InetSocketAddress remoteAddress) throws SSLPeerUnverifiedException {
		SSLSession session = context.getSSLSession();
		if (session == null) {
			return null;
		}

		List<X509Certificate> certificateChain = new ArrayList<>();
		for (Certificate certificate : session.getPeerCertificates()) {
			if (!(certificate instanceof X509Certificate x509Certificate)) {
				throw new SSLPeerUnverifiedException(
						"The peer supplied a non-X.509 certificate.");
			}
			certificateChain.add(x509Certificate);
		}
		String peerHost = session.getPeerHost();
		if (peerHost == null || peerHost.isBlank()) {
			peerHost = remoteAddress.getHostString();
		}
		int peerPort = session.getPeerPort() > 0
				? session.getPeerPort()
				: remoteAddress.getPort();
		return new TransportTlsSession(
				session.getProtocol(),
				session.getCipherSuite(),
				peerHost,
				peerPort,
				session.isValid(),
				certificateChain);
	}

	private TransportHeader toHeader(Header header) {
		return new TransportHeader(header.getName(), header.getValue());
	}

	private static BodyPayload readBounded(HttpEntity entity, long configuredLimit) throws IOException {
		if (entity == null) {
			return new BodyPayload(new byte[0], false);
		}
		int limit = Math.toIntExact(Math.min(configuredLimit, Integer.MAX_VALUE - 8L));
		try (InputStream input = entity.getContent();
				ByteArrayOutputStream output = new ByteArrayOutputStream(Math.min(limit, 8192))) {
			byte[] buffer = new byte[8192];
			while (output.size() < limit) {
				int remaining = limit - output.size();
				int read = input.read(buffer, 0, Math.min(buffer.length, remaining));
				if (read < 0) {
					return new BodyPayload(output.toByteArray(), false);
				}
				output.write(buffer, 0, read);
			}
			return new BodyPayload(output.toByteArray(), input.read() >= 0);
		}
	}

	private static void verifyRemoteAddress(
			InetSocketAddress remoteAddress,
			List<InetAddress> approvedAddresses) {
		InetAddress connectedAddress = remoteAddress.getAddress();
		if (connectedAddress == null || approvedAddresses.stream().noneMatch(connectedAddress::equals)) {
			throw failure(
					HttpTransportErrorCode.DNS_PIN_VIOLATION,
					"The connected address was not approved by the target policy.",
					null);
		}
	}

	private static void verifyTlsSessionPresent(
			ValidatedTarget target,
			TransportTlsSession tlsSession) {
		if ("https".equalsIgnoreCase(target.normalizedUri().getScheme()) && tlsSession == null) {
			throw failure(
					HttpTransportErrorCode.TLS_FAILURE,
					"The verified TLS session is not available for evidence capture.",
					null);
		}
	}

	private static boolean isRedirect(int statusCode) {
		return statusCode == 301
				|| statusCode == 302
				|| statusCode == 303
				|| statusCode == 307
				|| statusCode == 308;
	}

	private static Timeout timeout(Duration duration) {
		return Timeout.ofMilliseconds(Math.max(1, duration.toMillis()));
	}

	private static HttpTransportException failure(
			HttpTransportErrorCode code,
			String message,
			Throwable cause) {
		return cause == null
				? new HttpTransportException(code, message)
				: new HttpTransportException(code, message, cause);
	}

	private record BodyPayload(byte[] bytes, boolean truncated) {
	}

	private record ResponsePayload(
			int statusCode,
			String reasonPhrase,
			String protocol,
			List<TransportHeader> headers,
			byte[] body,
			boolean bodyTruncated,
			long declaredContentLength,
			InetSocketAddress remoteAddress,
			TransportTlsSession tlsSession) {
	}

	private static final class DnsPinViolationException extends IOException {

		private DnsPinViolationException(String message) {
			super(message);
		}
	}
}
