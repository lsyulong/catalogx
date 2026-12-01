CREATE TABLE cx_connection (
 id VARCHAR(64) PRIMARY KEY,
 workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
 name VARCHAR(120) NOT NULL,
 provider VARCHAR(32) NOT NULL CHECK (provider IN ('gravitino','swanlake')),
 endpoint VARCHAR(500) NOT NULL,
 auxiliary_endpoint VARCHAR(500) NOT NULL DEFAULT '',
 enabled BOOLEAN NOT NULL,
 encrypted_credential TEXT NOT NULL DEFAULT '',
 credential_revision BIGINT NOT NULL DEFAULT 0,
 version BIGINT NOT NULL DEFAULT 0,
 deleted BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX cx_connection_name_idx ON cx_connection(workspace_id,name) WHERE deleted=FALSE;
CREATE INDEX cx_connection_workspace_idx ON cx_connection(workspace_id,id) WHERE deleted=FALSE;
