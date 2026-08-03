ALTER TABLE scan
    ALTER COLUMN target_host_hash TYPE VARCHAR(64),
    ALTER COLUMN cancel_token_hash TYPE VARCHAR(64),
    ADD COLUMN cancel_requested_at TIMESTAMPTZ,
    ADD COLUMN error_code VARCHAR(80),
    ADD COLUMN error_message VARCHAR(500),
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE scan_task
    ADD COLUMN message_id UUID,
    ADD COLUMN deadline_at TIMESTAMPTZ,
    ADD COLUMN worker_id VARCHAR(128),
    ADD COLUMN error_message VARCHAR(500),
    ADD COLUMN updated_at TIMESTAMPTZ,
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

UPDATE scan_task task
SET message_id = task.id,
    deadline_at = scan.deadline_at,
    updated_at = task.created_at
FROM scan
WHERE scan.id = task.scan_id;

ALTER TABLE scan_task
    ALTER COLUMN message_id SET NOT NULL,
    ALTER COLUMN deadline_at SET NOT NULL,
    ALTER COLUMN updated_at SET NOT NULL,
    ADD CONSTRAINT scan_task_status_check CHECK (status IN (
        'READY',
        'RUNNING',
        'RETRY_WAIT',
        'SUCCEEDED',
        'FAILED',
        'CANCELLED'
    )),
    ADD CONSTRAINT scan_task_type_check CHECK (task_type IN (
        'SEED_VALIDATE_FETCH',
        'ROBOTS_SITEMAP_DISCOVERY',
        'CRAWL_PAGE',
        'BROWSER_PAGE',
        'LIGHTHOUSE_PAGE',
        'CONSOLIDATE_PAGE',
        'CONSISTENCY_SITE',
        'GENERATE_FIX_PACK',
        'BUILD_EXPORT'
    ));

DROP INDEX scan_task_claim_idx;

CREATE INDEX scan_task_claim_idx
    ON scan_task (available_at, created_at)
    WHERE status IN ('READY', 'RETRY_WAIT');

CREATE INDEX scan_task_running_lease_idx
    ON scan_task (started_at)
    WHERE status = 'RUNNING';
