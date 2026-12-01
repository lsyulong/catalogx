CREATE TABLE cx_execution_profile (
 id varchar(64) PRIMARY KEY, workspace_id varchar(64) NOT NULL REFERENCES cx_workspace(id), name varchar(120) NOT NULL,
 catalog_connection_id varchar(64) NOT NULL REFERENCES cx_connection(id), query_connection_id varchar(64) NOT NULL REFERENCES cx_connection(id),
 metalake varchar(128) NOT NULL, catalog varchar(128) NOT NULL, query_catalog varchar(128) NOT NULL, plan text NOT NULL,
 state varchar(20) NOT NULL CHECK(state IN ('DRAFT','APPLYING','READY','FAILED','UNKNOWN','REVOKED')), message varchar(1000) NOT NULL DEFAULT '',
 version bigint NOT NULL DEFAULT 0, catalog_revision bigint NOT NULL, query_revision bigint NOT NULL,
 member_sql_enabled boolean NOT NULL DEFAULT false CHECK(NOT member_sql_enabled),
 UNIQUE(workspace_id,name)
);
CREATE TABLE cx_execution_run (
 id varchar(64) PRIMARY KEY, workspace_id varchar(64) NOT NULL REFERENCES cx_workspace(id), actor_id varchar(64) NOT NULL REFERENCES cx_user(id),
 profile_id varchar(64) NOT NULL REFERENCES cx_execution_profile(id), profile_version bigint NOT NULL, auth_version bigint NOT NULL,
 sql text NOT NULL, mode varchar(10) NOT NULL CHECK(mode IN ('PREVIEW','EXPORT')),
 state varchar(20) NOT NULL CHECK(state IN ('QUEUED','RUNNING','SUCCEEDED','FAILED','CANCELLED','INTERRUPTED','EXPIRED')),
 message varchar(1000) NOT NULL DEFAULT '', created_at timestamptz NOT NULL, finished_at timestamptz, expires_at timestamptz,
 row_count bigint NOT NULL DEFAULT 0, byte_count bigint NOT NULL DEFAULT 0, max_rows bigint NOT NULL,
 truncated boolean NOT NULL DEFAULT false, sha256 varchar(64) NOT NULL DEFAULT '', version bigint NOT NULL DEFAULT 0
);
CREATE INDEX ix_execution_run_actor ON cx_execution_run(workspace_id,actor_id,created_at,id);
CREATE INDEX ix_execution_expiry ON cx_execution_run(expires_at) WHERE state='SUCCEEDED';
CREATE UNIQUE INDEX uq_execution_actor_active ON cx_execution_run(workspace_id,actor_id) WHERE state IN ('QUEUED','RUNNING');
