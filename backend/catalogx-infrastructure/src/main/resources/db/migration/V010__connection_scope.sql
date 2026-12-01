ALTER TABLE cx_connection ADD COLUMN scope_metalake varchar(128) NOT NULL DEFAULT '';
ALTER TABLE cx_connection ADD COLUMN scope_catalog varchar(128) NOT NULL DEFAULT '';
