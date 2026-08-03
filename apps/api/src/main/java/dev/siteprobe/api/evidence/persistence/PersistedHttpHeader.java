package dev.siteprobe.api.evidence.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import dev.siteprobe.api.observations.http.ObservedHttpHeader;

@Embeddable
final class PersistedHttpHeader {

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "value", nullable = false)
	private String value;

	@Column(name = "redacted", nullable = false)
	private boolean redacted;

	protected PersistedHttpHeader() {
	}

	private PersistedHttpHeader(String name, String value, boolean redacted) {
		this.name = name;
		this.value = value;
		this.redacted = redacted;
	}

	static PersistedHttpHeader from(ObservedHttpHeader header) {
		return new PersistedHttpHeader(header.name(), header.value(), header.redacted());
	}
}
