package dev.siteprobe.api.configuration;

import java.time.Duration;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("siteprobe.worker")
public record WorkerProperties(
		@NotNull Duration pollInterval,
		@NotNull Duration leaseTimeout,
		@Min(1) @Max(10) int maxAttempts,
		@NotNull Duration initialRetryDelay,
		@NotNull Duration maxRetryDelay) {

	public WorkerProperties {
		requirePositive(pollInterval, "pollInterval");
		requirePositive(leaseTimeout, "leaseTimeout");
		requireNonNegative(initialRetryDelay, "initialRetryDelay");
		requireNonNegative(maxRetryDelay, "maxRetryDelay");
		if (maxRetryDelay.compareTo(initialRetryDelay) < 0) {
			throw new IllegalArgumentException("maxRetryDelay must not be shorter than initialRetryDelay");
		}
	}

	private static void requirePositive(Duration value, String name) {
		if (value == null || value.isZero() || value.isNegative()) {
			throw new IllegalArgumentException(name + " must be positive");
		}
	}

	private static void requireNonNegative(Duration value, String name) {
		if (value == null || value.isNegative()) {
			throw new IllegalArgumentException(name + " must not be negative");
		}
	}
}
