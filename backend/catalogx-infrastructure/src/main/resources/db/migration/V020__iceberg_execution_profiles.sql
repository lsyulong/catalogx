ALTER TABLE cx_execution_profile DROP CONSTRAINT cx_execution_source_dialect;
ALTER TABLE cx_execution_profile ADD CONSTRAINT cx_execution_source_dialect
    CHECK ((source_provider IN ('jdbc-postgresql', 'lakehouse-iceberg') AND source_schema = '')
        OR (source_provider = 'jdbc-mysql' AND length(source_schema) > 0));
