CREATE TABLE factory_pause_state (
    scope varchar(253) PRIMARY KEY,
    paused boolean NOT NULL,
    reason varchar(1024),
    updated_at timestamptz NOT NULL
);

CREATE TABLE factory_publications (
    job_id varchar(36) PRIMARY KEY REFERENCES factory_jobs(id) ON DELETE CASCADE,
    repository varchar(512) NOT NULL,
    base_sha char(40) NOT NULL CHECK (base_sha ~ '^[0-9a-f]{40}$'),
    branch_name varchar(128) NOT NULL UNIQUE,
    commit_sha char(40) CHECK (commit_sha IS NULL OR commit_sha ~ '^[0-9a-f]{40}$'),
    pr_number integer CHECK (pr_number IS NULL OR pr_number >= 1),
    pr_url varchar(1024),
    status varchar(24) NOT NULL CHECK (status IN ('PENDING', 'PUBLISHED', 'REJECTED', 'FAILED')),
    failure_reason varchar(1024),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE INDEX factory_publications_repo_idx ON factory_publications (repository, created_at DESC);
