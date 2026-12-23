CREATE TABLE dtrack_reconcile_audit (
    id bigserial PRIMARY KEY,
    decided_at timestamptz NOT NULL DEFAULT now(),
    project_name varchar(255) NOT NULL,
    project_version varchar(255) NOT NULL,
    project_uuid varchar(36),
    action varchar(16) NOT NULL CHECK (action IN ('INACTIVATE', 'DELETE')),
    dry_run boolean NOT NULL,
    production_version varchar(255),
    foundation varchar(64),
    note text
);

CREATE INDEX dtrack_reconcile_audit_project_idx ON dtrack_reconcile_audit (project_name, project_version);
CREATE INDEX dtrack_reconcile_audit_time_idx ON dtrack_reconcile_audit (decided_at DESC);
