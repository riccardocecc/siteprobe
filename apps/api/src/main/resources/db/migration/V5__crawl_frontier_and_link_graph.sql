CREATE TABLE crawl_url (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    requested_url TEXT NOT NULL,
    normalized_key TEXT NOT NULL,
    depth INTEGER NOT NULL,
    source_type VARCHAR(24) NOT NULL,
    discovered_from_page_id UUID REFERENCES page (id) ON DELETE SET NULL,
    status VARCHAR(32) NOT NULL,
    page_id UUID UNIQUE REFERENCES page (id) ON DELETE SET NULL,
    reason TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT crawl_url_depth_check CHECK (depth >= 0),
    CONSTRAINT crawl_url_source_type_check CHECK (source_type IN ('SEED', 'LINK', 'SITEMAP')),
    CONSTRAINT crawl_url_status_check CHECK (status IN (
        'FETCHED', 'FAILED', 'SKIPPED_SCOPE', 'SKIPPED_DEPTH',
        'SKIPPED_BUDGET', 'SKIPPED_NOFOLLOW', 'SKIPPED_TRAP'
    )),
    CONSTRAINT crawl_url_scan_key_unique UNIQUE (scan_id, normalized_key)
);

CREATE INDEX crawl_url_scan_depth_idx ON crawl_url (scan_id, depth, status);
CREATE INDEX crawl_url_discovered_from_idx ON crawl_url (discovered_from_page_id);

CREATE TABLE link_edge (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    source_page_id UUID NOT NULL REFERENCES page (id) ON DELETE CASCADE,
    target_url TEXT NOT NULL,
    normalized_target_key TEXT,
    resolved_page_id UUID REFERENCES page (id) ON DELETE SET NULL,
    rel TEXT NOT NULL,
    anchor_text_hash VARCHAR(64) NOT NULL,
    position INTEGER NOT NULL,
    followable BOOLEAN NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT link_edge_position_check CHECK (position >= 0),
    CONSTRAINT link_edge_status_check CHECK (status IN (
        'RESOLVED', 'FAILED', 'SKIPPED_SCOPE', 'SKIPPED_DEPTH',
        'SKIPPED_BUDGET', 'SKIPPED_NOFOLLOW', 'SKIPPED_TRAP', 'INVALID'
    ))
);

CREATE INDEX link_edge_scan_source_idx ON link_edge (scan_id, source_page_id, position);
CREATE INDEX link_edge_target_idx ON link_edge (scan_id, normalized_target_key);
CREATE INDEX page_scan_depth_idx ON page (scan_id, depth, status);
