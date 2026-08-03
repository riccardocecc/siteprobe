package dev.siteprobe.api.httpfetch;

import java.util.Objects;

public final class HttpTransportException extends RuntimeException {

	private final HttpTransportErrorCode code;

	public HttpTransportException(HttpTransportErrorCode code, String message) {
		super(message);
		this.code = Objects.requireNonNull(code, "code must not be null");
	}

	public HttpTransportException(HttpTransportErrorCode code, String message, Throwable cause) {
		super(message, cause);
		this.code = Objects.requireNonNull(code, "code must not be null");
	}

	public HttpTransportErrorCode code() {
		return code;
	}
}
