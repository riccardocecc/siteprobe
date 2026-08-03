package dev.siteprobe.api.scan.orchestration;

public final class ScanSubmissionException extends RuntimeException {

	private final String code;

	ScanSubmissionException(String code, String message) {
		super(message);
		this.code = code;
	}

	public String code() {
		return code;
	}
}
