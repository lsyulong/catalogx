ALTER TABLE cx_user ADD COLUMN version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0);
ALTER TABLE cx_user ADD COLUMN auth_version BIGINT NOT NULL DEFAULT 0 CHECK (auth_version >= 0);
ALTER TABLE cx_user ADD COLUMN must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE cx_account_lock (id INT PRIMARY KEY CHECK (id = 1));
INSERT INTO cx_account_lock(id) VALUES(1);
