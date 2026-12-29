CREATE TABLE factory_outcome_records (
    seq bigserial PRIMARY KEY,
    job_id varchar(36) NOT NULL REFERENCES factory_jobs(id) ON DELETE CASCADE,
    outcome varchar(32) NOT NULL CHECK (outcome IN ('VERIFIED', 'ROLLED_BACK', 'CANCELLED', 'QUARANTINED', 'BLOCKED')),
    chronicle_event_id varchar(36) NOT NULL UNIQUE,
    event_timestamp timestamptz NOT NULL,
    recorded_at timestamptz NOT NULL,
    UNIQUE (job_id, outcome)
);

CREATE INDEX factory_outcome_records_job_idx ON factory_outcome_records (job_id, seq);

CREATE TABLE factory_project_reconciliations (
    job_id varchar(36) PRIMARY KEY REFERENCES factory_jobs(id) ON DELETE CASCADE,
    project_item_id varchar(128) NOT NULL,
    issue_ref varchar(256) NOT NULL,
    last_applied_status varchar(32) NOT NULL CHECK (last_applied_status IN (
        'BACKLOG', 'READY', 'RUNNING', 'REVIEWING', 'DEPLOYING', 'VERIFIED', 'BLOCKED'
    )),
    last_event_rank integer NOT NULL,
    last_event_at timestamptz NOT NULL,
    last_evidence_digest char(64) NOT NULL CHECK (last_evidence_digest ~ '^[0-9a-f]{64}$'),
    last_reconciled_at timestamptz NOT NULL
);

CREATE TABLE factory_reconcile_checkpoints (
    consumer_name varchar(64) PRIMARY KEY,
    last_seq bigint NOT NULL DEFAULT 0 CHECK (last_seq >= 0),
    updated_at timestamptz NOT NULL
);
