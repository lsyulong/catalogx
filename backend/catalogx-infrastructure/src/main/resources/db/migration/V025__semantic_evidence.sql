ALTER TABLE cx_execution_run
    ADD COLUMN semantic_definition_hash varchar(64),
    ADD COLUMN semantic_expression varchar(256),
    ADD COLUMN semantic_scope varchar(256),
    ADD COLUMN semantic_subset varchar(256);
