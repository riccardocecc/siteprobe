package dev.siteprobe.api.httpfetch;

import dev.siteprobe.api.targetsecurity.ValidatedTarget;

public interface HttpTransport {

	HttpTransportResponse execute(ValidatedTarget target);

	default HttpTransportResponse execute(ValidatedTarget target, FetchPurpose purpose) {
		return execute(target);
	}
}
