package dev.siteprobe.api.scan.domain;

import java.util.Objects;

public record ScanConfig(
		ScanProfile profile,
		int maxPages,
		int maxDepth,
		boolean respectRobots,
		boolean includeSubdomains,
		int browserPageBudget,
		int lighthousePageBudget,
		String locale,
		Viewport viewport) {

	public ScanConfig {
		Objects.requireNonNull(profile, "profile must not be null");
		Objects.requireNonNull(locale, "locale must not be null");
		Objects.requireNonNull(viewport, "viewport must not be null");
		requirePositive(maxPages, "maxPages");
		requireNonNegative(maxDepth, "maxDepth");
		requireNonNegative(browserPageBudget, "browserPageBudget");
		requireNonNegative(lighthousePageBudget, "lighthousePageBudget");
	}

	private static void requireNonNegative(int value, String field) {
		if (value < 0) {
			throw new IllegalArgumentException(field + " must not be negative");
		}
	}

	private static void requirePositive(int value, String field) {
		if (value < 1) {
			throw new IllegalArgumentException(field + " must be positive");
		}
	}

	public enum Viewport {
		MOBILE,
		DESKTOP
	}
}
