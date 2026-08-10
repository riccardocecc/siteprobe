CREATE TABLE page (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    http_observation_id UUID NOT NULL UNIQUE REFERENCES http_observation (id) ON DELETE CASCADE,
    requested_url TEXT NOT NULL,
    final_url TEXT NOT NULL,
    depth INTEGER NOT NULL,
    source_type VARCHAR(24) NOT NULL,
    status VARCHAR(24) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT page_depth_check CHECK (depth >= 0),
    CONSTRAINT page_source_type_check CHECK (source_type IN ('SEED', 'LINK', 'SITEMAP')),
    CONSTRAINT page_status_check CHECK (status IN ('COMPLETED', 'FAILED', 'SKIPPED'))
);

CREATE INDEX page_scan_idx ON page (scan_id, created_at);

CREATE TABLE dom_observation (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    page_id UUID NOT NULL UNIQUE REFERENCES page (id) ON DELETE CASCADE,
    http_observation_id UUID NOT NULL UNIQUE REFERENCES http_observation (id) ON DELETE CASCADE,
    kind VARCHAR(16) NOT NULL,
    url TEXT NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    document_sha256 VARCHAR(64) NOT NULL,
    title TEXT,
    language VARCHAR(64),
    element_count INTEGER NOT NULL,
    heading_count INTEGER NOT NULL,
    h1_count INTEGER NOT NULL,
    link_count INTEGER NOT NULL,
    image_count INTEGER NOT NULL,
    form_count INTEGER NOT NULL,
    script_count INTEGER NOT NULL,
    facts JSONB NOT NULL,
    CONSTRAINT dom_observation_kind_check CHECK (kind = 'STATIC'),
    CONSTRAINT dom_observation_count_check CHECK (
        element_count >= 0 AND heading_count >= 0 AND h1_count >= 0
        AND link_count >= 0 AND image_count >= 0 AND form_count >= 0 AND script_count >= 0
    )
);

CREATE INDEX dom_observation_scan_idx ON dom_observation (scan_id, observed_at);

CREATE TABLE finding (
    id UUID PRIMARY KEY,
    scan_id UUID NOT NULL REFERENCES scan (id) ON DELETE CASCADE,
    page_id UUID NOT NULL REFERENCES page (id) ON DELETE CASCADE,
    rule_id VARCHAR(160) NOT NULL,
    rule_version VARCHAR(32) NOT NULL,
    ruleset_version VARCHAR(64) NOT NULL,
    category VARCHAR(32) NOT NULL,
    classification VARCHAR(32) NOT NULL,
    severity VARCHAR(16) NOT NULL,
    confidence VARCHAR(16) NOT NULL,
    impact VARCHAR(16) NOT NULL,
    effort VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    title_simple TEXT NOT NULL,
    description_simple TEXT NOT NULL,
    title_developer TEXT NOT NULL,
    description_developer TEXT NOT NULL,
    recommendation TEXT NOT NULL,
    affected_url TEXT NOT NULL,
    first_observed_at TIMESTAMPTZ NOT NULL,
    source_engines JSONB NOT NULL,
    reference_urls JSONB NOT NULL,
    fix_templates JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT finding_category_check CHECK (category IN (
        'SECURITY', 'PERFORMANCE', 'ACCESSIBILITY', 'TECHNICAL_SEO',
        'INFRASTRUCTURE', 'PRIVACY', 'CRAWL', 'CONSISTENCY'
    )),
    CONSTRAINT finding_classification_check CHECK (classification IN (
        'ERROR', 'WARNING', 'OPPORTUNITY', 'PASSED', 'MANUAL_REVIEW',
        'NOT_APPLICABLE', 'EXECUTION_ERROR'
    )),
    CONSTRAINT finding_severity_check CHECK (severity IN ('CRITICAL', 'HIGH', 'MEDIUM', 'LOW', 'INFO')),
    CONSTRAINT finding_confidence_check CHECK (confidence IN ('HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT finding_impact_check CHECK (impact IN ('HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT finding_effort_check CHECK (effort IN ('HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT finding_status_check CHECK (status IN ('ACTIVE', 'RESOLVED', 'IGNORED')),
    CONSTRAINT finding_identity_unique UNIQUE (scan_id, page_id, rule_id, fingerprint)
);

CREATE INDEX finding_scan_filter_idx
    ON finding (scan_id, category, classification, severity, rule_id);

CREATE TABLE finding_evidence (
    id UUID PRIMARY KEY,
    finding_id UUID NOT NULL REFERENCES finding (id) ON DELETE CASCADE,
    evidence_index INTEGER NOT NULL,
    evidence_type VARCHAR(24) NOT NULL,
    observation_id UUID NOT NULL,
    source_url TEXT NOT NULL,
    selector TEXT,
    excerpt TEXT,
    redacted BOOLEAN NOT NULL,
    data JSONB NOT NULL,
    CONSTRAINT finding_evidence_index_check CHECK (evidence_index >= 0),
    CONSTRAINT finding_evidence_type_check CHECK (
        evidence_type IN ('HTTP_EXCHANGE', 'HTTP_HEADER', 'DOM_NODE')
    ),
    CONSTRAINT finding_evidence_order_unique UNIQUE (finding_id, evidence_index)
);

CREATE INDEX finding_evidence_finding_idx ON finding_evidence (finding_id, evidence_index);
