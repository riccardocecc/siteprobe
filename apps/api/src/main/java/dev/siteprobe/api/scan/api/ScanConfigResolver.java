package dev.siteprobe.api.scan.api;

import java.net.URI;
import java.net.URISyntaxException;

import org.springframework.stereotype.Component;

import dev.siteprobe.api.configuration.SiteProbeProperties;
import dev.siteprobe.api.scan.api.ScanApiModels.CreateScanRequest;
import dev.siteprobe.api.scan.api.ScanApiModels.ScanOptions;
import dev.siteprobe.api.scan.domain.ScanConfig;
import dev.siteprobe.api.scan.domain.ScanConfig.Viewport;
import dev.siteprobe.api.scan.domain.ScanProfile;
import dev.siteprobe.api.scan.orchestration.ScanSubmissionException;

@Component
final class ScanConfigResolver {

	private final SiteProbeProperties properties;

	ScanConfigResolver(SiteProbeProperties properties) {
		this.properties = properties;
	}

	ScanConfig resolve(CreateScanRequest request) {
		validateUri(request.url());
		Defaults defaults = defaults(request.profile());
		ScanOptions options = request.options();
		return new ScanConfig(
				request.profile(),
				value(options == null ? null : options.maxPages(), defaults.maxPages()),
				value(options == null ? null : options.maxDepth(), defaults.maxDepth()),
				value(options == null ? null : options.respectRobots(), true),
				value(options == null ? null : options.includeSubdomains(), false),
				value(options == null ? null : options.browserPageBudget(), defaults.browserPageBudget()),
				value(options == null ? null : options.lighthousePageBudget(), defaults.lighthousePageBudget()),
				value(options == null ? null : options.locale(), "en-US"),
				value(options == null ? null : options.viewport(), Viewport.MOBILE));
	}

	private Defaults defaults(ScanProfile profile) {
		return switch (profile) {
			case QUICK -> new Defaults(1, 0, 0, 0);
			case STANDARD, CUSTOM -> new Defaults(
					Math.min(25, properties.scan().maxPagesHard()),
					Math.min(3, properties.scan().maxDepthHard()),
					Math.min(5, properties.browser().maxPagesPerScan()),
					Math.min(2, properties.lighthouse().maxPagesPerScan()));
			case FULL -> new Defaults(
					properties.scan().maxPagesHard(),
					properties.scan().maxDepthHard(),
					properties.browser().maxPagesPerScan(),
					properties.lighthouse().maxPagesPerScan());
		};
	}

	private static void validateUri(String rawUrl) {
		try {
			URI uri = new URI(rawUrl);
			if (!uri.isAbsolute()) {
				throw invalidUrl();
			}
		}
		catch (URISyntaxException exception) {
			throw invalidUrl();
		}
	}

	private static ScanSubmissionException invalidUrl() {
		return new ScanSubmissionException("TARGET_URL_INVALID", "The target URL is not a valid absolute URI.");
	}

	private static int value(Integer value, int fallback) {
		return value == null ? fallback : value;
	}

	private static boolean value(Boolean value, boolean fallback) {
		return value == null ? fallback : value;
	}

	private static String value(String value, String fallback) {
		return value == null ? fallback : value;
	}

	private static Viewport value(Viewport value, Viewport fallback) {
		return value == null ? fallback : value;
	}

	private record Defaults(
			int maxPages,
			int maxDepth,
			int browserPageBudget,
			int lighthousePageBudget) {
	}
}
