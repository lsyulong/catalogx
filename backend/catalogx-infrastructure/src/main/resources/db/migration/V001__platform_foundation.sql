CREATE TABLE cx_user (
    id VARCHAR(64) PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    display_name VARCHAR(80) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    administrator BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE cx_workspace (
    id VARCHAR(64) PRIMARY KEY,
    slug VARCHAR(48) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL
);

CREATE TABLE cx_membership (
    id VARCHAR(64) PRIMARY KEY,
    workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
    user_id VARCHAR(64) NOT NULL REFERENCES cx_user(id),
    role VARCHAR(16) NOT NULL CHECK (role IN ('OWNER', 'EDITOR', 'VIEWER')),
    UNIQUE (workspace_id, user_id)
);
CREATE INDEX cx_membership_user_idx ON cx_membership(user_id);

CREATE TABLE cx_asset (
    id VARCHAR(64) PRIMARY KEY,
    workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
    name VARCHAR(120) NOT NULL,
    qualified_name VARCHAR(255) NOT NULL,
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('TABLE', 'VIEW', 'FILESET', 'TOPIC', 'MODEL')),
    description VARCHAR(2000) NOT NULL DEFAULT '',
    version BIGINT NOT NULL DEFAULT 0,
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE UNIQUE INDEX cx_asset_live_name_idx ON cx_asset(workspace_id, qualified_name) WHERE deleted = FALSE;
CREATE INDEX cx_asset_workspace_updated_idx ON cx_asset(workspace_id, updated_at DESC, id) WHERE deleted = FALSE;

CREATE TABLE cx_audit (
    id VARCHAR(64) PRIMARY KEY,
    workspace_id VARCHAR(64) REFERENCES cx_workspace(id),
    actor_id VARCHAR(64) NOT NULL REFERENCES cx_user(id),
    actor_name VARCHAR(80) NOT NULL,
    action VARCHAR(64) NOT NULL,
    target_id VARCHAR(64) NOT NULL,
    summary VARCHAR(255) NOT NULL,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX cx_audit_workspace_time_idx ON cx_audit(workspace_id, occurred_at DESC, id);
