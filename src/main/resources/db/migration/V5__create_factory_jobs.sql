CREATE TABLE factory_jobs (
    id varchar(36) PRIMARY KEY,
    request_id varchar(128) NOT NULL UNIQUE,
    domain varchar(253) NOT NULL,
    repository varchar(512) NOT NULL,
    default_branch varchar(128) NOT NULL,
    build_profile varchar(128) NOT NULL,
    checks jsonb NOT NULL CHECK (jsonb_typeof(checks) = 'array'),
    publisher jsonb NOT NULL CHECK (jsonb_typeof(publisher) = 'object'),
    base_sha char(40) NOT NULL CHECK (base_sha ~ '^[0-9a-f]{40}$'),
    attempt integer NOT NULL CHECK (attempt >= 1),
    policy jsonb NOT NULL CHECK (jsonb_typeof(policy) = 'object'),
    state varchar(24) NOT NULL CHECK (state IN (
        'RECEIVED',
        'PLANNED',
        'QUEUED',
        'RUNNING',
        'VALIDATING',
        'REVIEWING',
        'MERGING',
        'DEPLOYING',
        'VERIFIED',
        'RETRY_PENDING',
        'BLOCKED',
        'CANCELLED',
        'QUARANTINED',
        'ROLLED_BACK'
    )),
    cf_task_guid varchar(64),
    lease_owner varchar(128),
    lease_expires_at timestamptz,
    cancel_requested boolean NOT NULL DEFAULT false,
    cancellation_reason varchar(1024),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE INDEX factory_jobs_state_idx ON factory_jobs (state, updated_at DESC);
CREATE INDEX factory_jobs_domain_idx ON factory_jobs (domain, created_at DESC);
CREATE INDEX factory_jobs_lease_idx ON factory_jobs (lease_expires_at) WHERE lease_owner IS NOT NULL;

CREATE TABLE factory_job_transitions (
    id bigserial PRIMARY KEY,
    job_id varchar(36) NOT NULL REFERENCES factory_jobs(id) ON DELETE CASCADE,
    attempt integer NOT NULL CHECK (attempt >= 1),
    from_state varchar(24),
    to_state varchar(24) NOT NULL,
    reason varchar(1024),
    occurred_at timestamptz NOT NULL
);

CREATE INDEX factory_job_transitions_job_idx ON factory_job_transitions (job_id, id);
