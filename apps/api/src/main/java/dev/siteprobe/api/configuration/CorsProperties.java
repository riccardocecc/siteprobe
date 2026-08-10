package dev.siteprobe.api.configuration;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("siteprobe.cors")
public record CorsProperties(
		@NotEmpty List<@NotBlank String> allowedOrigins,
		@Positive long maxAgeSeconds) {

	public CorsProperties {
		allowedOrigins = List.copyOf(allowedOrigins);
	}
}
