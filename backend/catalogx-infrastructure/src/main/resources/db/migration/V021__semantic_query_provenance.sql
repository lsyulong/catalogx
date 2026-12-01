ALTER TABLE cx_execution_run
    ADD COLUMN semantic_model varchar(1024),
    ADD COLUMN semantic_metric varchar(255),
    ADD COLUMN semantic_source varchar(1024),
    ADD COLUMN semantic_asset_id varchar(64),
    ADD COLUMN semantic_fingerprint varchar(64),
    ADD CONSTRAINT cx_execution_semantic_source CHECK (
        (semantic_model IS NULL AND semantic_metric IS NULL AND semantic_source IS NULL
            AND semantic_asset_id IS NULL AND semantic_fingerprint IS NULL)
        OR
        (semantic_model IS NOT NULL AND semantic_metric IS NOT NULL AND semantic_source IS NOT NULL
            AND semantic_asset_id IS NOT NULL AND semantic_fingerprint IS NOT NULL)
    );
