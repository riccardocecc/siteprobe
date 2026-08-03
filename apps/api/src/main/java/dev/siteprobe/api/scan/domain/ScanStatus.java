package dev.siteprobe.api.scan.domain;

import java.util.EnumSet;
import java.util.Set;

public enum ScanStatus {
	QUEUED,
	VALIDATING,
	DISCOVERING,
	CRAWLING,
	BROWSER_ANALYSIS,
	LIGHTHOUSE,
	CONSOLIDATING,
	COMPLETED,
	PARTIAL,
	FAILED,
	CANCELLED;

	private static final Set<ScanStatus> TERMINAL = EnumSet.of(COMPLETED, PARTIAL, FAILED, CANCELLED);

	public boolean isTerminal() {
		return TERMINAL.contains(this);
	}
}
