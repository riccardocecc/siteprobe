package dev.siteprobe.api.configuration;

import java.net.URI;
import java.time.Duration;
import java.util.Set;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("siteprobe")
public record SiteProbeProperties(
		@NotNull URI publicBaseUrl,
		@NotBlank String rulesetVersion,
		@NotNull @Valid Scan scan,
		@NotNull @Valid Fetch fetch,
		@NotNull @Valid Browser browser,
		@NotNull @Valid Lighthouse lighthouse,
		@NotNull @Valid Retention retention) {

	public record Scan(
			@Min(1) @Max(1000) int maxPagesHard,
			@Min(0) @Max(20) int maxDepthHard,
			@NotNull Duration deadlineHard) {
	}

	public record Fetch(
			@NotNull Duration connectTimeout,
			@NotNull Duration requestTimeout,
			@Positive long maxHtmlBytes,
			@NotEmpty Set<@Min(1) @Max(65535) Integer> allowedPorts,
			@Min(0) @Max(20) int maxRedirects,
			@NotBlank String userAgent) {
	}

	public record Browser(
			@Min(0) int maxPagesPerScan,
			@NotNull Duration navigationTimeout,
			@NotNull Duration totalPageTimeout) {
	}

	public record Lighthouse(@Min(0) int maxPagesPerScan) {
	}

	public record Retention(@Positive int reportDays, @Positive int artifactDays) {
	}
}
