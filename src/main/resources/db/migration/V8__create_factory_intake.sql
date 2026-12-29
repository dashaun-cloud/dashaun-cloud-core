CREATE TABLE factory_job_intake (
    job_id varchar(36) PRIMARY KEY REFERENCES factory_jobs(id) ON DELETE CASCADE,
    domain varchar(253) NOT NULL,
    base_sha char(40) NOT NULL CHECK (base_sha ~ '^[0-9a-f]{40}$'),
    submitted_by varchar(128) NOT NULL,
    instruction varchar(4000) NOT NULL,
    change_fingerprint char(64) NOT NULL CHECK (change_fingerprint ~ '^[0-9a-f]{64}$'),
    no_op boolean NOT NULL DEFAULT false,
    no_op_reason varchar(1024),
    unified_diff text,
    modified_paths jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(modified_paths) = 'array'),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE INDEX factory_job_intake_fingerprint_idx
    ON factory_job_intake (domain, base_sha, change_fingerprint, created_at DESC);
