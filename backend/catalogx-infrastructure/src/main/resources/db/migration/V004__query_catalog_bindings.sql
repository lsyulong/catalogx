CREATE TABLE cx_query_catalog_binding (
    id VARCHAR(64) PRIMARY KEY,
    workspace_id VARCHAR(64) NOT NULL REFERENCES cx_workspace(id),
    metalake VARCHAR(128) NOT NULL,
    catalog VARCHAR(128) NOT NULL,
    query_catalog VARCHAR(128) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE (workspace_id, metalake, catalog)
);
