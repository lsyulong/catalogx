ALTER TABLE cx_execution_profile
    ADD COLUMN source_provider VARCHAR(40) NOT NULL DEFAULT 'jdbc-postgresql',
    ADD COLUMN source_schema VARCHAR(128) NOT NULL DEFAULT '';
ALTER TABLE cx_execution_profile ADD CONSTRAINT cx_execution_source_dialect
    CHECK ((source_provider = 'jdbc-postgresql' AND source_schema = '')
        OR (source_provider = 'jdbc-mysql' AND length(source_schema) > 0));
