ALTER TABLE cx_connection DROP CONSTRAINT cx_connection_provider_check;
ALTER TABLE cx_connection ADD CONSTRAINT cx_connection_provider_format
    CHECK (provider ~ '^[a-z][a-z0-9-]{1,31}$');
