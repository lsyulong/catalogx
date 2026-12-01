ALTER TABLE cx_scan_checkpoint ADD COLUMN discovered bigint NOT NULL DEFAULT 0;
ALTER TABLE cx_scan_checkpoint ADD COLUMN processed bigint NOT NULL DEFAULT 0;
UPDATE cx_scan_checkpoint c SET discovered=CASE WHEN phase='COMPLETE' THEN (SELECT total-missing_count FROM cx_sync_run r WHERE r.id=c.id) ELSE (SELECT count(*) FROM cx_scan_object s WHERE s.run_id=c.id) END, processed=CASE WHEN phase='COMPLETE' THEN (SELECT total-missing_count FROM cx_sync_run r WHERE r.id=c.id) ELSE (SELECT count(*) FROM cx_scan_object s WHERE s.run_id=c.id AND s.processed) END;
