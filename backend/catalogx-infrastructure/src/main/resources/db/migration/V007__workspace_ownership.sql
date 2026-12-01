ALTER TABLE cx_workspace ADD COLUMN ownership_version BIGINT NOT NULL DEFAULT 0 CHECK (ownership_version >= 0);
