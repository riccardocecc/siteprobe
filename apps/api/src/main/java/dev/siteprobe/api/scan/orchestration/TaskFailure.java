package dev.siteprobe.api.scan.orchestration;

record TaskFailure(String code, String message, boolean retryable, boolean cancelled) {

	static TaskFailure retryable(String code, String message) {
		return new TaskFailure(code, message, true, false);
	}

	static TaskFailure terminal(String code, String message) {
		return new TaskFailure(code, message, false, false);
	}

	static TaskFailure cancelled(String message) {
		return new TaskFailure("CANCELLED", message, false, true);
	}
}
