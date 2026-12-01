CREATE TABLE cx_sync_task (
 id VARCHAR(64) PRIMARY KEY,
 workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
 name VARCHAR(120) NOT NULL,
 metalake VARCHAR(128) NOT NULL,
 catalog VARCHAR(128) NOT NULL,
 schema_name VARCHAR(128) NOT NULL,
 kinds VARCHAR(40) NOT NULL,
 interval_seconds INT NOT NULL CHECK (interval_seconds = 0 OR interval_seconds BETWEEN 300 AND 86400),
 enabled BOOLEAN NOT NULL,
 owner_id VARCHAR(64) NOT NULL REFERENCES cx_user(id),
 version BIGINT NOT NULL DEFAULT 0,
 next_scan_at TIMESTAMPTZ NOT NULL,
 deleted BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX cx_sync_task_due_idx ON cx_sync_task(next_scan_at,id) WHERE deleted = FALSE AND enabled = TRUE AND interval_seconds > 0;
CREATE TABLE cx_sync_run (
 id VARCHAR(64) PRIMARY KEY,
 workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
 task_id VARCHAR(64) NOT NULL REFERENCES cx_sync_task(id),
 actor_id VARCHAR(64) NOT NULL REFERENCES cx_user(id),
 state VARCHAR(24) NOT NULL CHECK (state IN ('SCANNING','READY','APPLIED','FAILED','CANCELLED','INTERRUPTED')),
 started_at TIMESTAMPTZ NOT NULL,
 finished_at TIMESTAMPTZ,
 lease_until TIMESTAMPTZ NOT NULL,
 total INT NOT NULL DEFAULT 0,
 new_count INT NOT NULL DEFAULT 0,
 updated_count INT NOT NULL DEFAULT 0,
 missing_count INT NOT NULL DEFAULT 0,
 conflict_count INT NOT NULL DEFAULT 0,
 message VARCHAR(255) NOT NULL DEFAULT ''
);
CREATE UNIQUE INDEX cx_sync_run_active_idx ON cx_sync_run(task_id) WHERE state IN ('SCANNING','READY');
CREATE INDEX cx_sync_run_workspace_idx ON cx_sync_run(workspace_id,started_at DESC,id);
CREATE TABLE cx_sync_change (
 id VARCHAR(64) PRIMARY KEY,
 workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
 run_id VARCHAR(64) NOT NULL REFERENCES cx_sync_run(id),
 source VARCHAR(1000) NOT NULL,
 qualified_name VARCHAR(255) NOT NULL,
 name VARCHAR(120) NOT NULL,
 kind VARCHAR(16) NOT NULL,
 description VARCHAR(2000) NOT NULL,
 action VARCHAR(16) NOT NULL CHECK (action IN ('NEW','UPDATED','UNCHANGED','MISSING','CONFLICT')),
 asset_id VARCHAR(64),
 asset_version BIGINT,
 observation_version BIGINT,
 reason VARCHAR(255) NOT NULL DEFAULT '',
 UNIQUE(run_id,source)
);
CREATE INDEX cx_sync_change_run_idx ON cx_sync_change(workspace_id,run_id,id);
CREATE TABLE cx_asset_observation (
 id VARCHAR(64) PRIMARY KEY,
 workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
 asset_id VARCHAR(64) NOT NULL REFERENCES cx_asset(id),
 source VARCHAR(1000) NOT NULL,
 source_scope VARCHAR(1200) NOT NULL,
 name VARCHAR(120) NOT NULL,
 kind VARCHAR(16) NOT NULL,
 description VARCHAR(2000) NOT NULL,
 state VARCHAR(16) NOT NULL CHECK (state IN ('PRESENT','MISSING')),
 version BIGINT NOT NULL DEFAULT 0,
 observed_at TIMESTAMPTZ NOT NULL,
 UNIQUE(workspace_id,source),
 UNIQUE(workspace_id,asset_id)
);
CREATE INDEX cx_asset_observation_scope_idx ON cx_asset_observation(workspace_id,source_scope,kind);
