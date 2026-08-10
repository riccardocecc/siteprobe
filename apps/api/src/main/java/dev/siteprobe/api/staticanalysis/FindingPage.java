package dev.siteprobe.api.staticanalysis;

import java.util.List;

public record FindingPage(long total, List<FindingSnapshot> items) {
	public FindingPage {
		items = List.copyOf(items);
	}
}
