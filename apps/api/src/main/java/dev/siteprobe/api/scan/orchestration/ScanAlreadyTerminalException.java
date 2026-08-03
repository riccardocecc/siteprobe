package dev.siteprobe.api.scan.orchestration;

import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.scan.domain.ScanStatus;

public final class ScanAlreadyTerminalException extends RuntimeException {

	private final ScanId scanId;
	private final ScanStatus status;

	ScanAlreadyTerminalException(ScanId scanId, ScanStatus status) {
		super("Scan " + scanId + " is already " + status + ".");
		this.scanId = scanId;
		this.status = status;
	}

	public ScanId scanId() {
		return scanId;
	}

	public ScanStatus status() {
		return status;
	}
}
