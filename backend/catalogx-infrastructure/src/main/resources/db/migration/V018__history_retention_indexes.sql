ALTER TABLE cx_execution_profile ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now();
CREATE INDEX ix_query_history_retention ON cx_query_run(finished_at,id) WHERE state<>'RUNNING';
CREATE INDEX ix_managed_history_retention ON cx_execution_run(finished_at,id) WHERE state IN ('FAILED','CANCELLED','INTERRUPTED','EXPIRED');
CREATE INDEX ix_sync_history_retention ON cx_sync_run(finished_at,id) WHERE state IN ('APPLIED','FAILED','CANCELLED','INTERRUPTED');
CREATE INDEX ix_audit_retention ON cx_audit(occurred_at,id);
