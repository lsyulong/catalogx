CREATE TABLE cx_query_run (
    id VARCHAR(64) PRIMARY KEY,
    workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
    actor_id VARCHAR(64) NOT NULL REFERENCES cx_user(id),
    sql TEXT NOT NULL CHECK (length(sql) BETWEEN 1 AND 10000),
    max_rows INT NOT NULL CHECK (max_rows BETWEEN 1 AND 1000),
    state VARCHAR(24) NOT NULL CHECK (state IN ('RUNNING','SUCCEEDED','FAILED','CANCELLED','INTERRUPTED')),
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE,
    row_count INT NOT NULL DEFAULT 0,
    truncated BOOLEAN NOT NULL DEFAULT FALSE,
    message VARCHAR(255) NOT NULL DEFAULT ''
);
CREATE INDEX cx_query_run_actor_idx ON cx_query_run(workspace_id, actor_id, started_at DESC, id);

CREATE TABLE cx_saved_analysis (
    id VARCHAR(64) PRIMARY KEY,
    workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
    actor_id VARCHAR(64) NOT NULL REFERENCES cx_user(id),
    name VARCHAR(120) NOT NULL,
    sql TEXT NOT NULL CHECK (length(sql) BETWEEN 1 AND 10000),
    max_rows INT NOT NULL CHECK (max_rows BETWEEN 1 AND 1000),
    version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX cx_saved_analysis_actor_idx ON cx_saved_analysis(workspace_id, actor_id, updated_at DESC, id);

CREATE TABLE cx_upstream_operation (
    id VARCHAR(64) PRIMARY KEY,
    workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
    actor_id VARCHAR(64) NOT NULL REFERENCES cx_user(id),
    operation_id VARCHAR(120) NOT NULL,
    state VARCHAR(24) NOT NULL CHECK (state IN ('PENDING','SUCCEEDED','FAILED','UNKNOWN')),
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE,
    message VARCHAR(255) NOT NULL DEFAULT ''
);
CREATE INDEX cx_upstream_operation_workspace_idx ON cx_upstream_operation(workspace_id, started_at DESC, id);
