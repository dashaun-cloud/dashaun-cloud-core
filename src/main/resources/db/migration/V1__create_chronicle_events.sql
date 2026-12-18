CREATE TABLE chronicle_events (
    id varchar(36) PRIMARY KEY,
    timestamp timestamptz NOT NULL,
    domain varchar(253) NOT NULL,
    repo varchar(512) NOT NULL,
    category varchar(16) NOT NULL CHECK (category IN ('UPGRADE', 'SECURITY', 'RESTAGE', 'FEATURE', 'CHAOS', 'LAUNCH')),
    summary varchar(1024) NOT NULL,
    visibility varchar(16) NOT NULL CHECK (visibility IN ('PUBLIC', 'GITHUB_AUTH')),
    source varchar(128) NOT NULL,
    details jsonb NOT NULL CHECK (jsonb_typeof(details) = 'object')
);

CREATE INDEX chronicle_events_timeline_idx ON chronicle_events (timestamp DESC, id DESC);
CREATE INDEX chronicle_events_domain_timeline_idx ON chronicle_events (domain, timestamp DESC, id DESC);
CREATE INDEX chronicle_events_category_timeline_idx ON chronicle_events (category, timestamp DESC, id DESC);
CREATE INDEX chronicle_events_details_idx ON chronicle_events USING gin (details);
