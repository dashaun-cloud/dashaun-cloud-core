CREATE TABLE factory_pr_checks (
    id bigserial PRIMARY KEY,
    job_id varchar(36) NOT NULL REFERENCES factory_jobs(id) ON DELETE CASCADE,
    repository varchar(512) NOT NULL,
    pr_number integer NOT NULL CHECK (pr_number >= 1),
    base_sha char(40) NOT NULL CHECK (base_sha ~ '^[0-9a-f]{40}$'),
    head_sha char(40) NOT NULL CHECK (head_sha ~ '^[0-9a-f]{40}$'),
    check_name varchar(128) NOT NULL,
    passed boolean NOT NULL,
    summary varchar(1024),
    checked_at timestamptz NOT NULL,
    UNIQUE (job_id, base_sha, head_sha, check_name)
);

CREATE INDEX factory_pr_checks_job_sha_idx ON factory_pr_checks (job_id, base_sha, head_sha);

CREATE TABLE factory_repository_merge_locks (
    repository varchar(512) PRIMARY KEY,
    holder_job_id varchar(36) NOT NULL REFERENCES factory_jobs(id) ON DELETE CASCADE,
    acquired_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL
);

CREATE TABLE factory_deliveries (
    job_id varchar(36) PRIMARY KEY REFERENCES factory_jobs(id) ON DELETE CASCADE,
    repository varchar(512) NOT NULL,
    pr_number integer NOT NULL CHECK (pr_number >= 1),
    verified_base_sha char(40) NOT NULL CHECK (verified_base_sha ~ '^[0-9a-f]{40}$'),
    verified_head_sha char(40) NOT NULL CHECK (verified_head_sha ~ '^[0-9a-f]{40}$'),
    merge_commit_sha char(40) CHECK (merge_commit_sha IS NULL OR merge_commit_sha ~ '^[0-9a-f]{40}$'),
    previous_healthy_sha char(40) NOT NULL CHECK (previous_healthy_sha ~ '^[0-9a-f]{40}$'),
    workflow_name varchar(255) NOT NULL,
    workflow_run_id bigint,
    workflow_run_url varchar(1024),
    workflow_conclusion varchar(64),
    smoke_status varchar(32) NOT NULL CHECK (smoke_status IN ('PENDING', 'PASSED', 'FAILED')),
    smoke_summary varchar(1024),
    recovery_commit_sha char(40) CHECK (recovery_commit_sha IS NULL OR recovery_commit_sha ~ '^[0-9a-f]{40}$'),
    recovery_run_id bigint,
    state varchar(32) NOT NULL CHECK (state IN (
        'VERIFYING',
        'MERGED',
        'DEPLOYING',
        'VERIFIED',
        'SMOKE_FAILED',
        'RECOVERING',
        'ROLLED_BACK',
        'STALE'
    )),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE INDEX factory_deliveries_repo_idx ON factory_deliveries (repository, updated_at DESC);
