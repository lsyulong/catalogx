ALTER TABLE cx_execution_run ADD COLUMN integrity_manifest_sha256 varchar(64) NOT NULL DEFAULT ''
    CHECK (integrity_manifest_sha256 = '' OR integrity_manifest_sha256 ~ '^[0-9a-f]{64}$');
