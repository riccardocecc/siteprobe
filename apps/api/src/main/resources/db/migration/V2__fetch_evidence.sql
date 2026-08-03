ALTER TABLE artifact
    ALTER COLUMN checksum_sha256 TYPE VARCHAR(64);

CREATE TABLE http_observation (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    hop_index INTEGER NOT NULL,
    url TEXT NOT NULL,
    remote_address TEXT NOT NULL,
    remote_port INTEGER NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    duration_millis BIGINT NOT NULL,
    status_code INTEGER NOT NULL,
    reason_phrase TEXT NOT NULL,
    protocol VARCHAR(32) NOT NULL,
    body_sha256 VARCHAR(64) NOT NULL,
    body_truncated BOOLEAN NOT NULL,
    declared_content_length BIGINT NOT NULL,
    captured_body_size BIGINT NOT NULL,
    body_storage VARCHAR(16) NOT NULL,
    inline_body BYTEA,
    artifact_id UUID REFERENCES artifact (id),
    CONSTRAINT http_observation_hop_check CHECK (hop_index >= 0),
    CONSTRAINT http_observation_remote_port_check CHECK (remote_port BETWEEN 1 AND 65535),
    CONSTRAINT http_observation_duration_check CHECK (duration_millis >= 0),
    CONSTRAINT http_observation_status_check CHECK (status_code BETWEEN 100 AND 999),
    CONSTRAINT http_observation_declared_length_check CHECK (declared_content_length >= -1),
    CONSTRAINT http_observation_captured_size_check CHECK (captured_body_size >= 0),
    CONSTRAINT http_observation_storage_check CHECK (
        (body_storage = 'INLINE' AND inline_body IS NOT NULL AND artifact_id IS NULL)
        OR
        (body_storage = 'ARTIFACT' AND inline_body IS NULL AND artifact_id IS NOT NULL)
    )
);

CREATE INDEX http_observation_scan_idx ON http_observation (scan_id, observed_at);
CREATE INDEX http_observation_artifact_idx ON http_observation (artifact_id)
    WHERE artifact_id IS NOT NULL;

CREATE TABLE http_observation_approved_address (
    http_observation_id UUID NOT NULL REFERENCES http_observation (id) ON DELETE CASCADE,
    address_index INTEGER NOT NULL,
    address_value TEXT NOT NULL,
    PRIMARY KEY (http_observation_id, address_index)
);

CREATE TABLE http_observation_header (
    http_observation_id UUID NOT NULL REFERENCES http_observation (id) ON DELETE CASCADE,
    header_index INTEGER NOT NULL,
    name TEXT NOT NULL,
    value TEXT NOT NULL,
    redacted BOOLEAN NOT NULL,
    PRIMARY KEY (http_observation_id, header_index)
);

CREATE TABLE tls_observation (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    http_observation_id UUID NOT NULL UNIQUE REFERENCES http_observation (id) ON DELETE CASCADE,
    hop_index INTEGER NOT NULL,
    url TEXT NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    protocol VARCHAR(32) NOT NULL,
    cipher_suite VARCHAR(160) NOT NULL,
    peer_host TEXT NOT NULL,
    peer_port INTEGER NOT NULL,
    session_valid BOOLEAN NOT NULL,
    trust_validated BOOLEAN NOT NULL,
    hostname_verified BOOLEAN NOT NULL,
    CONSTRAINT tls_observation_hop_check CHECK (hop_index >= 0),
    CONSTRAINT tls_observation_peer_port_check CHECK (peer_port BETWEEN 1 AND 65535)
);

CREATE INDEX tls_observation_scan_idx ON tls_observation (scan_id, observed_at);

CREATE TABLE tls_certificate_observation (
    id UUID PRIMARY KEY,
    tls_observation_id UUID NOT NULL REFERENCES tls_observation (id) ON DELETE CASCADE,
    chain_index INTEGER NOT NULL,
    version INTEGER NOT NULL,
    subject_distinguished_name TEXT NOT NULL,
    issuer_distinguished_name TEXT NOT NULL,
    serial_number_hex TEXT NOT NULL,
    fingerprint_sha256 VARCHAR(64) NOT NULL,
    signature_algorithm VARCHAR(160) NOT NULL,
    public_key_algorithm VARCHAR(80) NOT NULL,
    valid_from TIMESTAMPTZ NOT NULL,
    valid_until TIMESTAMPTZ NOT NULL,
    valid_at_observation_time BOOLEAN NOT NULL,
    certificate_authority BOOLEAN NOT NULL,
    CONSTRAINT tls_certificate_chain_index_check CHECK (chain_index >= 0),
    CONSTRAINT tls_certificate_version_check CHECK (version > 0),
    CONSTRAINT tls_certificate_chain_unique UNIQUE (tls_observation_id, chain_index)
);

CREATE INDEX tls_certificate_observation_tls_idx
    ON tls_certificate_observation (tls_observation_id, chain_index);
CREATE INDEX tls_certificate_observation_fingerprint_idx
    ON tls_certificate_observation (fingerprint_sha256);

CREATE TABLE tls_certificate_dns_san (
    tls_certificate_id UUID NOT NULL REFERENCES tls_certificate_observation (id) ON DELETE CASCADE,
    value_index INTEGER NOT NULL,
    value TEXT NOT NULL,
    PRIMARY KEY (tls_certificate_id, value_index)
);

CREATE TABLE tls_certificate_ip_san (
    tls_certificate_id UUID NOT NULL REFERENCES tls_certificate_observation (id) ON DELETE CASCADE,
    value_index INTEGER NOT NULL,
    value TEXT NOT NULL,
    PRIMARY KEY (tls_certificate_id, value_index)
);

CREATE TABLE tls_certificate_key_usage (
    tls_certificate_id UUID NOT NULL REFERENCES tls_certificate_observation (id) ON DELETE CASCADE,
    value_index INTEGER NOT NULL,
    value VARCHAR(80) NOT NULL,
    PRIMARY KEY (tls_certificate_id, value_index)
);

CREATE TABLE tls_certificate_extended_key_usage (
    tls_certificate_id UUID NOT NULL REFERENCES tls_certificate_observation (id) ON DELETE CASCADE,
    value_index INTEGER NOT NULL,
    value VARCHAR(160) NOT NULL,
    PRIMARY KEY (tls_certificate_id, value_index)
);
