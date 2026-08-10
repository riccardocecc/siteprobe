package dev.siteprobe.api.httpfetch;

import java.net.URI;
import java.util.Objects;

public final class FetchTargetRejectedException extends RuntimeException {

	private final String reasonCode;
	private final URI targetUrl;

	public FetchTargetRejectedException(String reasonCode, URI targetUrl, String message) {
		super(message);
		this.reasonCode = Objects.requireNonNull(reasonCode, "reasonCode must not be null");
		this.targetUrl = Objects.requireNonNull(targetUrl, "targetUrl must not be null");
	}

	public String reasonCode() {
		return reasonCode;
	}

	public URI targetUrl() {
		return targetUrl;
	}
}
