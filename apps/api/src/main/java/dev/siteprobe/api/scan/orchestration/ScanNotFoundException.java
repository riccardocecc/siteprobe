package dev.siteprobe.api.scan.orchestration;

import dev.siteprobe.api.scan.domain.ScanId;

public final class ScanNotFoundException extends RuntimeException {

	ScanNotFoundException(ScanId scanId) {
		super("Scan " + scanId + " was not found.");
	}
}
