CREATE TABLE factory_work_queue (
    id varchar(36) PRIMARY KEY,
    dedupe_key varchar(160) NOT NULL UNIQUE,
    domain varchar(253) NOT NULL,
    repository varchar(512) NOT NULL,
    priority varchar(32) NOT NULL CHECK (priority IN ('INCIDENT', 'SECURITY_PATCH', 'EXPLICIT_REQUEST', 'SMALL_IMPROVEMENT')),
    priority_rank integer NOT NULL,
    base_sha char(40) NOT NULL CHECK (base_sha ~ '^[0-9a-f]{40}$'),
    instruction varchar(2000) NOT NULL,
    cve_id varchar(64),
    allowed_paths jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(allowed_paths) = 'array'),
    gpu_units integer NOT NULL DEFAULT 0 CHECK (gpu_units >= 0),
    estimated_cost_usd numeric(10, 4) NOT NULL DEFAULT 0,
    actual_cost_usd numeric(10, 4),
    human_intervened boolean NOT NULL DEFAULT false,
    status varchar(24) NOT NULL CHECK (status IN ('QUEUED', 'DISPATCHED', 'VERIFIED', 'ROLLED_BACK', 'QUARANTINED', 'CANCELLED')),
    job_id varchar(36) REFERENCES factory_jobs(id) ON DELETE SET NULL,
    dispatch_outbox_id varchar(36),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    max_attempts integer NOT NULL CHECK (max_attempts >= 1),
    last_error varchar(1024),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE INDEX factory_work_queue_priority_idx
    ON factory_work_queue (status, priority_rank DESC, created_at ASC);
CREATE INDEX factory_work_queue_repo_idx
    ON factory_work_queue (repository, status, updated_at DESC);

CREATE TABLE factory_repo_quarantine (
    repository varchar(512) PRIMARY KEY,
    consecutive_failures integer NOT NULL DEFAULT 0 CHECK (consecutive_failures >= 0),
    quarantined boolean NOT NULL DEFAULT false,
    reason varchar(1024),
    quarantined_at timestamptz,
    updated_at timestamptz NOT NULL
);
