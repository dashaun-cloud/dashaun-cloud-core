CREATE TABLE factory_dispatch_outbox (
    id varchar(36) PRIMARY KEY,
    dedupe_key varchar(160) NOT NULL UNIQUE,
    job_id varchar(36) NOT NULL REFERENCES factory_jobs(id) ON DELETE CASCADE,
    specialist varchar(32) NOT NULL CHECK (specialist IN ('PLANNER', 'CODER', 'TESTER', 'REVIEWER')),
    event_type varchar(64) NOT NULL,
    correlation_id varchar(64) NOT NULL,
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    dispatch_mode varchar(16) NOT NULL CHECK (dispatch_mode IN ('RABBITMQ', 'DIRECT')),
    status varchar(24) NOT NULL CHECK (status IN (
        'PENDING', 'PUBLISHED', 'IN_FLIGHT', 'COMPLETED', 'RETRY_SCHEDULED', 'DEAD_LETTERED'
    )),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    max_attempts integer NOT NULL CHECK (max_attempts >= 1),
    worker_id varchar(128),
    lease_expires_at timestamptz,
    next_attempt_at timestamptz NOT NULL,
    last_error varchar(1024),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE INDEX factory_dispatch_outbox_pending_idx
    ON factory_dispatch_outbox (status, next_attempt_at, created_at);
CREATE INDEX factory_dispatch_outbox_job_idx
    ON factory_dispatch_outbox (job_id, created_at DESC);

CREATE TABLE factory_dispatch_dedupe (
    dedupe_key varchar(160) PRIMARY KEY,
    outbox_id varchar(36) NOT NULL REFERENCES factory_dispatch_outbox(id) ON DELETE CASCADE,
    job_id varchar(36) NOT NULL,
    specialist varchar(32) NOT NULL,
    completed_by varchar(128) NOT NULL,
    completed_at timestamptz NOT NULL
);
