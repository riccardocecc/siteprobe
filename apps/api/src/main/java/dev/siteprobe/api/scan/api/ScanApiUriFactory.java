package dev.siteprobe.api.scan.api;

import java.net.URI;

import org.springframework.stereotype.Component;

import dev.siteprobe.api.configuration.SiteProbeProperties;
import dev.siteprobe.api.scan.domain.ScanId;

@Component
final class ScanApiUriFactory {

	private final URI publicBaseUrl;

	ScanApiUriFactory(SiteProbeProperties properties) {
		this.publicBaseUrl = properties.publicBaseUrl();
	}

	String statusUrl(ScanId scanId) {
		return publicBaseUrl.resolve("/api/v1/scans/" + scanId).toString();
	}

	String reportUrl(ScanId scanId) {
		return publicBaseUrl.resolve("/api/v1/scans/" + scanId + "/report").toString();
	}
}
