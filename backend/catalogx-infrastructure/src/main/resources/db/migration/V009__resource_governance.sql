CREATE TABLE cx_asset_profile (
 id varchar(64) PRIMARY KEY REFERENCES cx_asset(id), workspace_id varchar(64) NOT NULL REFERENCES cx_workspace(id),
 tags text NOT NULL DEFAULT '[]', owner_id varchar(64) NOT NULL DEFAULT '', restricted boolean NOT NULL DEFAULT false,
 status varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','CERTIFIED','DEPRECATED')),
 metadata text NOT NULL DEFAULT '{}', search_text text NOT NULL DEFAULT '', observed_at timestamptz,
 version bigint NOT NULL DEFAULT 0
);
CREATE INDEX ix_asset_profile_workspace ON cx_asset_profile(workspace_id,id);
CREATE TABLE cx_access_request (
 id varchar(64) PRIMARY KEY, workspace_id varchar(64) NOT NULL REFERENCES cx_workspace(id), asset_id varchar(64) NOT NULL REFERENCES cx_asset(id),
 user_id varchar(64) NOT NULL REFERENCES cx_user(id), action varchar(20) NOT NULL CHECK(action IN ('VIEW','MANAGE','QUERY','EXPORT')),
 reason varchar(1000) NOT NULL, state varchar(20) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','APPROVED','DENIED','CANCELLED')),
 decision varchar(1000) NOT NULL DEFAULT '', expires_at timestamptz, created_at timestamptz NOT NULL DEFAULT now(), version bigint NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uq_pending_request ON cx_access_request(workspace_id,asset_id,user_id,action) WHERE state='PENDING';
CREATE INDEX ix_requests_workspace ON cx_access_request(workspace_id,created_at,id);
CREATE TABLE cx_resource_grant (
 id varchar(64) PRIMARY KEY, workspace_id varchar(64) NOT NULL REFERENCES cx_workspace(id), asset_id varchar(64) NOT NULL REFERENCES cx_asset(id),
 user_id varchar(64) NOT NULL REFERENCES cx_user(id), action varchar(20) NOT NULL CHECK(action IN ('VIEW','MANAGE','QUERY','EXPORT')),
 expires_at timestamptz NOT NULL, revoked boolean NOT NULL DEFAULT false, version bigint NOT NULL DEFAULT 0
);
CREATE INDEX ix_grant_lookup ON cx_resource_grant(workspace_id,asset_id,user_id,action,expires_at) WHERE NOT revoked;
CREATE TABLE cx_lineage_edge (
 id varchar(64) PRIMARY KEY, workspace_id varchar(64) NOT NULL REFERENCES cx_workspace(id), event_id varchar(200) NOT NULL,
 source_id varchar(64) NOT NULL REFERENCES cx_asset(id), target_id varchar(64) NOT NULL REFERENCES cx_asset(id),
 source varchar(120) NOT NULL, observed_at timestamptz NOT NULL,
 UNIQUE(workspace_id,event_id)
);
CREATE INDEX ix_lineage_from ON cx_lineage_edge(workspace_id,source_id,observed_at,id);
CREATE INDEX ix_lineage_to ON cx_lineage_edge(workspace_id,target_id,observed_at,id);
