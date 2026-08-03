package dev.siteprobe.api.configuration;

import java.nio.file.Path;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("siteprobe.evidence")
public record EvidencePersistenceProperties(
		@Positive long inlineBodyMaxBytes,
		@NotNull Path artifactDirectory,
		@NotBlank @Size(min = 32) String signedUrlSecret) {
}
