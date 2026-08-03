package dev.siteprobe.api.targetsecurity;

import java.util.Objects;

public final class TargetPolicyException extends RuntimeException {

	private final TargetPolicyErrorCode code;

	public TargetPolicyException(TargetPolicyErrorCode code, String message) {
		super(message);
		this.code = Objects.requireNonNull(code, "code must not be null");
	}

	public TargetPolicyException(TargetPolicyErrorCode code, String message, Throwable cause) {
		super(message, cause);
		this.code = Objects.requireNonNull(code, "code must not be null");
	}

	public TargetPolicyErrorCode code() {
		return code;
	}
}
