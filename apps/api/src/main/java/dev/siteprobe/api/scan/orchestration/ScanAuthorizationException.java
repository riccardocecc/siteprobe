package dev.siteprobe.api.scan.orchestration;

public final class ScanAuthorizationException extends RuntimeException {

	ScanAuthorizationException() {
		super("The cancellation token is not valid for this scan.");
	}
}
