package dev.siteprobe.api.scan.orchestration;

import java.util.UUID;

final class ScanCancelledException extends RuntimeException {

	ScanCancelledException(UUID scanId) {
		super("Scan " + scanId + " has been cancelled.");
	}
}
