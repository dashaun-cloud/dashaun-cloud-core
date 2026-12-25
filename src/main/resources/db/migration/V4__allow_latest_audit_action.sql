ALTER TABLE dtrack_reconcile_audit DROP CONSTRAINT dtrack_reconcile_audit_action_check;
ALTER TABLE dtrack_reconcile_audit ADD CONSTRAINT dtrack_reconcile_audit_action_check
    CHECK (action IN ('INACTIVATE', 'DELETE', 'LATEST'));
