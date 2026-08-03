package dev.siteprobe.api.httpfetch;

public enum SecureFetchErrorCode {
	REDIRECT_REJECTED,
	REDIRECT_LIMIT_REACHED,
	REDIRECT_LOOP,
	TRANSPORT_FAILURE,
	CANCELLED
}
