CREATE TABLE cx_openlineage_run (
    workspace_id varchar(64) NOT NULL REFERENCES cx_workspace(id) ON DELETE CASCADE,
    run_id varchar(36) NOT NULL,
    job_namespace varchar(128) NOT NULL,
    job_name varchar(255) NOT NULL,
    started_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    datasets text NOT NULL,
    PRIMARY KEY (workspace_id, run_id)
);

CREATE INDEX ix_openlineage_run_expiry ON cx_openlineage_run(expires_at);
