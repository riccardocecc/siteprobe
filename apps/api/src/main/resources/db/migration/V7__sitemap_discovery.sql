CREATE TABLE sitemap_observation (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    parent_observation_id UUID REFERENCES sitemap_observation (id) ON DELETE SET NULL,
    discovery_source VARCHAR(16) NOT NULL,
    requested_url TEXT NOT NULL,
    final_url TEXT NOT NULL,
    http_observation_id UUID REFERENCES http_observation (id) ON DELETE SET NULL,
    status VARCHAR(24) NOT NULL,
    document_kind VARCHAR(16),
    nesting_depth INTEGER NOT NULL,
    parse_valid BOOLEAN NOT NULL,
    body_truncated BOOLEAN NOT NULL,
    entry_count INTEGER NOT NULL,
    error_code VARCHAR(80),
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT sitemap_observation_source_check CHECK (
        discovery_source IN ('ROBOTS', 'DEFAULT', 'INDEX')
    ),
    CONSTRAINT sitemap_observation_status_check CHECK (
        status IN (
            'AVAILABLE', 'UNAVAILABLE', 'UNREACHABLE', 'INVALID',
            'SKIPPED_SCOPE', 'SKIPPED_BUDGET'
        )
    ),
    CONSTRAINT sitemap_observation_kind_check CHECK (
        document_kind IS NULL OR document_kind IN ('URLSET', 'INDEX')
    ),
    CONSTRAINT sitemap_observation_count_check CHECK (
        nesting_depth >= 0 AND entry_count >= 0
    )
);

CREATE INDEX sitemap_observation_scan_idx
    ON sitemap_observation (scan_id, status, nesting_depth);
CREATE INDEX sitemap_observation_parent_idx
    ON sitemap_observation (parent_observation_id);

CREATE TABLE sitemap_entry (
    sitemap_observation_id UUID NOT NULL REFERENCES sitemap_observation (id) ON DELETE CASCADE,
    entry_index INTEGER NOT NULL,
    entry_type VARCHAR(16) NOT NULL,
    location TEXT NOT NULL,
    last_modified TEXT,
    normalized_key TEXT,
    status VARCHAR(24) NOT NULL,
    reason TEXT,
    PRIMARY KEY (sitemap_observation_id, entry_index),
    CONSTRAINT sitemap_entry_index_check CHECK (entry_index >= 0),
    CONSTRAINT sitemap_entry_type_check CHECK (entry_type IN ('URL', 'SITEMAP')),
    CONSTRAINT sitemap_entry_status_check CHECK (
        status IN (
            'ACCEPTED', 'DUPLICATE', 'SKIPPED_SCOPE', 'SKIPPED_INVALID',
            'SKIPPED_BUDGET', 'SKIPPED_NESTING'
        )
    )
);

CREATE INDEX sitemap_entry_location_idx
    ON sitemap_entry (sitemap_observation_id, entry_type, status);

ALTER TABLE crawl_url
    ADD COLUMN sitemap_observation_id UUID
        REFERENCES sitemap_observation (id) ON DELETE SET NULL;

CREATE INDEX crawl_url_sitemap_observation_idx
    ON crawl_url (sitemap_observation_id)
    WHERE sitemap_observation_id IS NOT NULL;
