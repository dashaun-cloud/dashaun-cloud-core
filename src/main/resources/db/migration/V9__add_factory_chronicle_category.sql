ALTER TABLE chronicle_events DROP CONSTRAINT chronicle_events_category_check;
ALTER TABLE chronicle_events ADD CONSTRAINT chronicle_events_category_check
    CHECK (category IN ('UPGRADE', 'SECURITY', 'RESTAGE', 'FEATURE', 'CHAOS', 'LAUNCH', 'RELEASE', 'FACTORY'));
