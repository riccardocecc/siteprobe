package dev.siteprobe.api.httpfetch;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

final class TlsTestMaterial {

	private static final String CERTIFICATE_RESOURCE = "/tls/pinned-test-cert.pem";
	private static final String PRIVATE_KEY_RESOURCE = "/tls/pinned-test-key.pem";
	private static final char[] KEY_PASSWORD = "siteprobe-test".toCharArray();

	private TlsTestMaterial() {
	}

	static X509Certificate certificate() {
		try (InputStream input = resource(CERTIFICATE_RESOURCE)) {
			return (X509Certificate) CertificateFactory.getInstance("X.509")
				.generateCertificate(input);
		}
		catch (GeneralSecurityException | IOException exception) {
			throw new IllegalStateException("Cannot load the test certificate", exception);
		}
	}

	static SSLContext clientContext() {
		try {
			KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
			trustStore.load(null, null);
			trustStore.setCertificateEntry("pinned-test", certificate());
			TrustManagerFactory trustManagerFactory = TrustManagerFactory.getInstance(
					TrustManagerFactory.getDefaultAlgorithm());
			trustManagerFactory.init(trustStore);

			SSLContext context = SSLContext.getInstance("TLS");
			context.init(null, trustManagerFactory.getTrustManagers(), new SecureRandom());
			return context;
		}
		catch (GeneralSecurityException | IOException exception) {
			throw new IllegalStateException("Cannot create the test client TLS context", exception);
		}
	}

	static SSLContext serverContext() {
		try {
			KeyStore keyStore = KeyStore.getInstance("PKCS12");
			keyStore.load(null, null);
			keyStore.setKeyEntry(
					"pinned-test",
					privateKey(),
					KEY_PASSWORD,
					new java.security.cert.Certificate[] {certificate()});
			KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance(
					KeyManagerFactory.getDefaultAlgorithm());
			keyManagerFactory.init(keyStore, KEY_PASSWORD);

			SSLContext context = SSLContext.getInstance("TLS");
			context.init(keyManagerFactory.getKeyManagers(), null, new SecureRandom());
			return context;
		}
		catch (GeneralSecurityException | IOException exception) {
			throw new IllegalStateException("Cannot create the test server TLS context", exception);
		}
	}

	private static PrivateKey privateKey() throws GeneralSecurityException, IOException {
		String pem;
		try (InputStream input = resource(PRIVATE_KEY_RESOURCE)) {
			pem = new String(input.readAllBytes(), StandardCharsets.US_ASCII);
		}
		String base64 = pem
			.replace("-----BEGIN PRIVATE KEY-----", "")
			.replace("-----END PRIVATE KEY-----", "")
			.replaceAll("\\s", "");
		return KeyFactory.getInstance("RSA").generatePrivate(
				new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
	}

	private static InputStream resource(String path) {
		InputStream input = TlsTestMaterial.class.getResourceAsStream(path);
		if (input == null) {
			throw new IllegalStateException("Missing test resource: " + path);
		}
		return input;
	}
}
