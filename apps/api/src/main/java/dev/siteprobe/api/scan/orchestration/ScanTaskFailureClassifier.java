package dev.siteprobe.api.scan.orchestration;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import dev.siteprobe.api.evidence.persistence.EvidencePersistenceErrorCode;
import dev.siteprobe.api.evidence.persistence.EvidencePersistenceException;
import dev.siteprobe.api.httpfetch.HttpTransportErrorCode;
import dev.siteprobe.api.httpfetch.HttpTransportException;
import dev.siteprobe.api.httpfetch.SecureFetchErrorCode;
import dev.siteprobe.api.httpfetch.SecureFetchException;
import dev.siteprobe.api.targetsecurity.TargetPolicyErrorCode;
import dev.siteprobe.api.targetsecurity.TargetPolicyException;

@Component
final class ScanTaskFailureClassifier {

	TaskFailure classify(Throwable throwable) {
		if (throwable instanceof ScanCancelledException) {
			return TaskFailure.cancelled(throwable.getMessage());
		}
		if (throwable instanceof SecureFetchException exception) {
			if (exception.code() == SecureFetchErrorCode.CANCELLED) {
				return TaskFailure.cancelled(exception.getMessage());
			}
			if (exception.code() == SecureFetchErrorCode.TRANSPORT_FAILURE
					&& exception.getCause() instanceof HttpTransportException transport) {
				return isRetryable(transport.code())
						? TaskFailure.retryable(transport.code().name(), exception.getMessage())
						: TaskFailure.terminal(transport.code().name(), exception.getMessage());
			}
			return TaskFailure.terminal(exception.code().name(), exception.getMessage());
		}
		if (throwable instanceof TargetPolicyException exception) {
			return exception.code() == TargetPolicyErrorCode.TARGET_DNS_UNRESOLVED
					? TaskFailure.retryable(exception.code().name(), exception.getMessage())
					: TaskFailure.terminal(exception.code().name(), exception.getMessage());
		}
		if (throwable instanceof EvidencePersistenceException exception) {
			return exception.code() == EvidencePersistenceErrorCode.ARTIFACT_WRITE_FAILED
					? TaskFailure.retryable(exception.code().name(), exception.getMessage())
					: TaskFailure.terminal(exception.code().name(), exception.getMessage());
		}
		if (throwable instanceof DataAccessException) {
			return TaskFailure.retryable("PERSISTENCE_UNAVAILABLE", throwable.getMessage());
		}
		return TaskFailure.terminal("INTERNAL_ERROR", throwable.getMessage());
	}

	private static boolean isRetryable(HttpTransportErrorCode code) {
		return code == HttpTransportErrorCode.CONNECT_TIMEOUT
				|| code == HttpTransportErrorCode.RESPONSE_TIMEOUT
				|| code == HttpTransportErrorCode.CONNECTION_FAILED
				|| code == HttpTransportErrorCode.IO_FAILURE;
	}
}
