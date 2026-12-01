ALTER TABLE cx_audit ALTER COLUMN actor_id DROP NOT NULL;
ALTER TABLE cx_workspace ADD COLUMN staged_objects bigint NOT NULL DEFAULT 0 CHECK(staged_objects>=0);
UPDATE cx_workspace w SET staged_objects=(SELECT count(*) FROM cx_scan_object s WHERE s.workspace_id=w.id);
CREATE INDEX ix_oidc_sid_expiry ON cx_oidc_sid(expires_at);
CREATE INDEX ix_oidc_logout_replay_expiry ON cx_oidc_logout_replay(expires_at);
