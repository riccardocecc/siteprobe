package dev.siteprobe.api.evidence.persistence;

import java.util.Objects;

public final class EvidencePersistenceException extends RuntimeException {

	private final EvidencePersistenceErrorCode code;

	public EvidencePersistenceException(
			EvidencePersistenceErrorCode code,
			String message) {
		super(message);
		this.code = Objects.requireNonNull(code, "code must not be null");
	}

	public EvidencePersistenceException(
			EvidencePersistenceErrorCode code,
			String message,
			Throwable cause) {
		super(message, cause);
		this.code = Objects.requireNonNull(code, "code must not be null");
	}

	public EvidencePersistenceErrorCode code() {
		return code;
	}
}
