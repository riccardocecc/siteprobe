package dev.siteprobe.api.httpfetch;

public enum HttpTransportErrorCode {
	CONNECT_TIMEOUT,
	RESPONSE_TIMEOUT,
	TLS_FAILURE,
	DNS_PIN_VIOLATION,
	CONNECTION_FAILED,
	IO_FAILURE
}
