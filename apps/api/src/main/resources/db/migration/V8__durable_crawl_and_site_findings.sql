ALTER TABLE crawl_url
    DROP CONSTRAINT crawl_url_status_check;

ALTER TABLE robots_observation
    DROP CONSTRAINT robots_observation_scan_origin_unique;

CREATE INDEX robots_observation_scan_origin_idx
    ON robots_observation (scan_id, origin, observed_at DESC);

ALTER TABLE crawl_url
    ADD COLUMN task_id UUID REFERENCES scan_task (id) ON DELETE SET NULL,
    ADD COLUMN final_url TEXT,
    ADD COLUMN final_status_code INTEGER,
    ADD COLUMN content_type VARCHAR(160),
    ADD COLUMN content_sha256 VARCHAR(64),
    ADD COLUMN canonical_url TEXT,
    ADD COLUMN redirect_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN path_template TEXT,
    ADD COLUMN query_key_set TEXT,
    ADD COLUMN priority INTEGER NOT NULL DEFAULT 100,
    ADD COLUMN fetched_at TIMESTAMPTZ,
    ADD CONSTRAINT crawl_url_status_check CHECK (status IN (
        'DISCOVERED', 'FETCHING', 'FETCHED', 'FAILED', 'SKIPPED_SCOPE',
        'SKIPPED_DEPTH', 'SKIPPED_BUDGET', 'SKIPPED_NOFOLLOW',
        'SKIPPED_TRAP', 'SKIPPED_ROBOTS', 'SKIPPED_CONTENT_TYPE'
    )),
    ADD CONSTRAINT crawl_url_final_status_check CHECK (
        final_status_code IS NULL OR final_status_code BETWEEN 100 AND 999
    ),
    ADD CONSTRAINT crawl_url_redirect_count_check CHECK (redirect_count >= 0),
    ADD CONSTRAINT crawl_url_priority_check CHECK (priority >= 0);

CREATE INDEX crawl_url_frontier_idx
    ON crawl_url (scan_id, status, priority, depth, created_at);
CREATE INDEX crawl_url_task_idx ON crawl_url (task_id) WHERE task_id IS NOT NULL;
CREATE INDEX crawl_url_content_hash_idx
    ON crawl_url (scan_id, content_sha256) WHERE content_sha256 IS NOT NULL;

ALTER TABLE link_edge
    DROP CONSTRAINT link_edge_status_check;

ALTER TABLE link_edge
    ADD COLUMN link_kind VARCHAR(24) NOT NULL DEFAULT 'ANCHOR',
    ADD COLUMN target_fragment_hash VARCHAR(64),
    ADD COLUMN primary_navigation BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN external BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN target_status_code INTEGER,
    ADD COLUMN target_redirected BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT link_edge_status_check CHECK (status IN (
        'PENDING', 'RESOLVED', 'FAILED', 'BROKEN', 'REDIRECT',
        'SKIPPED_SCOPE', 'SKIPPED_DEPTH', 'SKIPPED_BUDGET',
        'SKIPPED_NOFOLLOW', 'SKIPPED_TRAP', 'SKIPPED_ROBOTS',
        'SKIPPED_CONTENT_TYPE', 'INVALID'
    )),
    ADD CONSTRAINT link_edge_kind_check CHECK (
        link_kind IN ('ANCHOR', 'CANONICAL', 'HTTP_HEADER')
    ),
    ADD CONSTRAINT link_edge_target_status_check CHECK (
        target_status_code IS NULL OR target_status_code BETWEEN 100 AND 999
    );

CREATE INDEX link_edge_scan_status_idx ON link_edge (scan_id, status);

CREATE TABLE crawl_scan_state (
    scan_id UUID PRIMARY KEY REFERENCES scan (id) ON DELETE CASCADE,
    seed_crawl_url_id UUID NOT NULL REFERENCES crawl_url (id) ON DELETE CASCADE,
    seed_origin TEXT NOT NULL,
    final_origin TEXT NOT NULL,
    max_pages INTEGER NOT NULL,
    max_depth INTEGER NOT NULL,
    max_requests INTEGER NOT NULL,
    max_transferred_bytes BIGINT NOT NULL,
    max_discovered_urls INTEGER NOT NULL,
    max_query_variants_per_path INTEGER NOT NULL,
    include_subdomains BOOLEAN NOT NULL,
    respect_robots BOOLEAN NOT NULL,
    requests_used INTEGER NOT NULL DEFAULT 0,
    transferred_bytes BIGINT NOT NULL DEFAULT 0,
    robots_incomplete BOOLEAN NOT NULL DEFAULT FALSE,
    sitemap_incomplete BOOLEAN NOT NULL DEFAULT FALSE,
    duplicate_expansion_stopped BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT crawl_state_budget_check CHECK (
        max_pages >= 1 AND max_depth >= 0 AND max_requests >= 1
        AND max_transferred_bytes >= 1 AND max_discovered_urls >= 1
        AND max_query_variants_per_path >= 1 AND requests_used >= 0
        AND transferred_bytes >= 0
    )
);

CREATE TABLE crawl_pattern_budget (
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    pattern_type VARCHAR(32) NOT NULL,
    pattern_key TEXT NOT NULL,
    accepted_count INTEGER NOT NULL,
    limit_value INTEGER NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (scan_id, pattern_type, pattern_key),
    CONSTRAINT crawl_pattern_type_check CHECK (
        pattern_type IN ('QUERY_PATH', 'QUERY_KEY_SET', 'PATH_TEMPLATE', 'CALENDAR', 'PAGINATION')
    ),
    CONSTRAINT crawl_pattern_count_check CHECK (
        accepted_count >= 0 AND limit_value >= 1
    )
);

CREATE TABLE crawl_origin_health (
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    origin TEXT NOT NULL,
    request_count INTEGER NOT NULL DEFAULT 0,
    failure_count INTEGER NOT NULL DEFAULT 0,
    timeout_count INTEGER NOT NULL DEFAULT 0,
    server_error_count INTEGER NOT NULL DEFAULT 0,
    circuit_open BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (scan_id, origin),
    CONSTRAINT crawl_origin_health_count_check CHECK (
        request_count >= 0 AND failure_count >= 0 AND timeout_count >= 0
        AND server_error_count >= 0
    )
);

CREATE TABLE crawl_site_fact (
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    fact_key VARCHAR(160) NOT NULL,
    fact_value JSONB NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (scan_id, fact_key)
);

ALTER TABLE finding
    ALTER COLUMN page_id DROP NOT NULL,
    DROP CONSTRAINT finding_identity_unique;

CREATE UNIQUE INDEX finding_identity_unique
    ON finding (scan_id, COALESCE(page_id, '00000000-0000-0000-0000-000000000000'::uuid), rule_id, fingerprint);

ALTER TABLE finding_evidence
    DROP CONSTRAINT finding_evidence_type_check;

ALTER TABLE finding_evidence
    ADD CONSTRAINT finding_evidence_type_check CHECK (
        evidence_type IN (
            'HTTP_EXCHANGE', 'HTTP_HEADER', 'DOM_NODE',
            'CRAWL_GRAPH', 'ROBOTS', 'SITEMAP'
        )
    );
