package dev.siteprobe.api.httpfetch;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import dev.siteprobe.api.observations.http.ObservedHttpHeader;

class HttpHeaderRedactorTests {

	@Test
	void removesCredentialsQueriesAndFragmentsFromLocations() {
		ObservedHttpHeader header = HttpHeaderRedactor.redact(new TransportHeader(
				"Location",
				"https://user:password@example.com/path?token=secret&flag#private"));

		assertThat(header).isEqualTo(new ObservedHttpHeader(
				"Location",
				"https://<redacted>@example.com/path?token=<redacted>&<redacted>",
				true));
	}

	@Test
	void preservesCookieAttributesWhileRemovingItsValue() {
		ObservedHttpHeader header = HttpHeaderRedactor.redact(new TransportHeader(
				"Set-Cookie",
				"session=secret; Secure; HttpOnly; SameSite=Lax"));

		assertThat(header.value())
			.isEqualTo("session=<redacted>; Secure; HttpOnly; SameSite=Lax");
		assertThat(header.redacted()).isTrue();
	}

	@Test
	void leavesNonSensitiveHeadersUntouched() {
		ObservedHttpHeader header = HttpHeaderRedactor.redact(new TransportHeader(
				"Content-Type",
				"text/html; charset=utf-8"));

		assertThat(header).isEqualTo(new ObservedHttpHeader(
				"Content-Type",
				"text/html; charset=utf-8",
				false));
	}
}
