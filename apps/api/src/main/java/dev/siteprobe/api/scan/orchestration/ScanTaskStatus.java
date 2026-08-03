package dev.siteprobe.api.scan.orchestration;

public enum ScanTaskStatus {
	READY,
	RUNNING,
	RETRY_WAIT,
	SUCCEEDED,
	FAILED,
	CANCELLED;

	public boolean isTerminal() {
		return this == SUCCEEDED || this == FAILED || this == CANCELLED;
	}
}
