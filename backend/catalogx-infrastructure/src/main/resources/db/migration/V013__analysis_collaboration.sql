ALTER TABLE cx_saved_analysis ADD COLUMN folder varchar(200) NOT NULL DEFAULT '';
ALTER TABLE cx_saved_analysis ADD COLUMN tags text NOT NULL DEFAULT '[]';
ALTER TABLE cx_saved_analysis ADD COLUMN shared boolean NOT NULL DEFAULT false;
CREATE TABLE cx_analysis_version (
 id varchar(100) PRIMARY KEY, analysis_id varchar(64) NOT NULL REFERENCES cx_saved_analysis(id) ON DELETE CASCADE,
 workspace_id varchar(64) NOT NULL, actor_id varchar(64) NOT NULL, name varchar(120) NOT NULL, sql text NOT NULL,
 max_rows integer NOT NULL, version bigint NOT NULL, updated_at timestamptz NOT NULL,
 folder varchar(200) NOT NULL, tags text NOT NULL, shared boolean NOT NULL,
 UNIQUE(analysis_id,version)
);
CREATE INDEX ix_analysis_shared ON cx_saved_analysis(workspace_id,shared,updated_at,id);
CREATE INDEX ix_analysis_version ON cx_analysis_version(workspace_id,analysis_id,version);
INSERT INTO cx_analysis_version SELECT id||':'||version,id,workspace_id,actor_id,name,sql,max_rows,version,updated_at,folder,tags,shared FROM cx_saved_analysis;
CREATE FUNCTION cx_snapshot_analysis() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO cx_analysis_version VALUES(NEW.id||':'||NEW.version,NEW.id,NEW.workspace_id,NEW.actor_id,NEW.name,NEW.sql,NEW.max_rows,NEW.version,NEW.updated_at,NEW.folder,NEW.tags,NEW.shared);
 RETURN NEW;
END; $$;
CREATE TRIGGER cx_analysis_snapshot AFTER INSERT OR UPDATE ON cx_saved_analysis FOR EACH ROW EXECUTE FUNCTION cx_snapshot_analysis();
