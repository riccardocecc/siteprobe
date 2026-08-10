CREATE TABLE robots_observation (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    origin TEXT NOT NULL,
    requested_url TEXT NOT NULL,
    final_url TEXT NOT NULL,
    http_observation_id UUID REFERENCES http_observation (id) ON DELETE SET NULL,
    status VARCHAR(24) NOT NULL,
    parse_valid BOOLEAN NOT NULL,
    applied_user_agent VARCHAR(160),
    error_code VARCHAR(80),
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT robots_observation_status_check CHECK (
        status IN ('AVAILABLE', 'UNAVAILABLE', 'UNREACHABLE', 'INVALID')
    ),
    CONSTRAINT robots_observation_scan_origin_unique UNIQUE (scan_id, origin)
);

CREATE INDEX robots_observation_scan_idx ON robots_observation (scan_id, status);

CREATE TABLE robots_sitemap_directive (
    robots_observation_id UUID NOT NULL REFERENCES robots_observation (id) ON DELETE CASCADE,
    directive_index INTEGER NOT NULL,
    sitemap_url TEXT NOT NULL,
    PRIMARY KEY (robots_observation_id, directive_index),
    CONSTRAINT robots_sitemap_directive_index_check CHECK (directive_index >= 0)
);

ALTER TABLE crawl_url
    ADD COLUMN robots_observation_id UUID REFERENCES robots_observation (id) ON DELETE SET NULL,
    ADD COLUMN robots_allowed BOOLEAN,
    ADD COLUMN robots_user_agent VARCHAR(160),
    ADD COLUMN robots_rule TEXT;

ALTER TABLE crawl_url DROP CONSTRAINT crawl_url_status_check;
ALTER TABLE crawl_url ADD CONSTRAINT crawl_url_status_check CHECK (status IN (
    'FETCHED', 'FAILED', 'SKIPPED_SCOPE', 'SKIPPED_DEPTH',
    'SKIPPED_BUDGET', 'SKIPPED_NOFOLLOW', 'SKIPPED_TRAP',
    'SKIPPED_ROBOTS', 'SKIPPED_CONTENT_TYPE'
));

ALTER TABLE link_edge DROP CONSTRAINT link_edge_status_check;
ALTER TABLE link_edge ADD CONSTRAINT link_edge_status_check CHECK (status IN (
    'RESOLVED', 'FAILED', 'SKIPPED_SCOPE', 'SKIPPED_DEPTH',
    'SKIPPED_BUDGET', 'SKIPPED_NOFOLLOW', 'SKIPPED_TRAP',
    'SKIPPED_ROBOTS', 'SKIPPED_CONTENT_TYPE', 'INVALID'
));
