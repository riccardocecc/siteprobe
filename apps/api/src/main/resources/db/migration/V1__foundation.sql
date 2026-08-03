CREATE TABLE scan (
    id UUID PRIMARY KEY,
    requested_url TEXT NOT NULL,
    normalized_url TEXT,
    target_host_hash CHAR(64),
    profile VARCHAR(16) NOT NULL,
    status VARCHAR(32) NOT NULL,
    config JSONB NOT NULL,
    cancel_token_hash CHAR(64) NOT NULL,
    ruleset_version VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    deadline_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT scan_profile_check
        CHECK (profile IN ('QUICK', 'STANDARD', 'FULL', 'CUSTOM')),
    CONSTRAINT scan_status_check
        CHECK (status IN (
            'QUEUED',
            'VALIDATING',
            'DISCOVERING',
            'CRAWLING',
            'BROWSER_ANALYSIS',
            'LIGHTHOUSE',
            'CONSOLIDATING',
            'COMPLETED',
            'PARTIAL',
            'FAILED',
            'CANCELLED'
        ))
);

CREATE INDEX scan_status_created_at_idx ON scan (status, created_at);
CREATE INDEX scan_target_host_hash_idx ON scan (target_host_hash);

CREATE TABLE scan_task (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id),
    task_type VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL,
    attempt INTEGER NOT NULL DEFAULT 0,
    idempotency_key VARCHAR(160) NOT NULL,
    payload JSONB NOT NULL,
    available_at TIMESTAMPTZ NOT NULL,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    error_code VARCHAR(80),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT scan_task_attempt_check CHECK (attempt >= 0),
    CONSTRAINT scan_task_idempotency_key_unique UNIQUE (idempotency_key)
);

CREATE INDEX scan_task_scan_id_idx ON scan_task (scan_id);
CREATE INDEX scan_task_claim_idx ON scan_task (status, available_at);

CREATE TABLE artifact (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id),
    object_key TEXT NOT NULL,
    media_type VARCHAR(160) NOT NULL,
    checksum_sha256 CHAR(64) NOT NULL,
    size_bytes BIGINT NOT NULL,
    visibility VARCHAR(16) NOT NULL,
    retention_until TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT artifact_size_check CHECK (size_bytes >= 0),
    CONSTRAINT artifact_visibility_check CHECK (visibility IN ('PRIVATE', 'SHAREABLE')),
    CONSTRAINT artifact_object_key_unique UNIQUE (object_key)
);

CREATE INDEX artifact_scan_id_idx ON artifact (scan_id);
CREATE INDEX artifact_retention_until_idx ON artifact (retention_until);
