CREATE TABLE cx_scan_settings (
 id varchar(64) PRIMARY KEY REFERENCES cx_sync_task(id), workspace_id varchar(64) NOT NULL REFERENCES cx_workspace(id),
 connection_id varchar(64) NOT NULL REFERENCES cx_connection(id), max_objects integer NOT NULL CHECK(max_objects BETWEEN 1 AND 100000),
 timeout_seconds integer NOT NULL CHECK(timeout_seconds BETWEEN 30 AND 3600), version bigint NOT NULL
);
CREATE TABLE cx_scan_checkpoint (
 id varchar(64) PRIMARY KEY REFERENCES cx_sync_run(id), workspace_id varchar(64) NOT NULL REFERENCES cx_workspace(id),task_id varchar(64) NOT NULL REFERENCES cx_sync_task(id),
 connection_id varchar(64) NOT NULL REFERENCES cx_connection(id),task_version bigint NOT NULL,settings_version bigint NOT NULL,connection_version bigint NOT NULL,
 max_objects integer NOT NULL,timeout_seconds integer NOT NULL,executor varchar(64) NOT NULL,
 phase varchar(16) NOT NULL CHECK(phase IN ('INVENTORY','DETAILS','VERIFY','COMPLETE'))
);
CREATE TABLE cx_scan_object (
 id varchar(64) PRIMARY KEY, workspace_id varchar(64) NOT NULL,run_id varchar(64) NOT NULL REFERENCES cx_sync_run(id),
 kind varchar(16) NOT NULL,name varchar(120) NOT NULL,source varchar(1000),qualified_name varchar(255),description varchar(2000),
 processed boolean NOT NULL DEFAULT false,verified boolean NOT NULL DEFAULT false,
 UNIQUE(run_id,kind,name)
);
CREATE INDEX ix_scan_pending ON cx_scan_object(workspace_id,run_id,processed,kind,name);
CREATE INDEX ix_scan_source ON cx_scan_object(workspace_id,run_id,source);
