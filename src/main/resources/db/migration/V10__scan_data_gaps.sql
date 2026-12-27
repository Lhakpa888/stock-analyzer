-- How many analyzed stocks in a scan lacked enough data, and the most common reason (Task 14).
-- V8 is left free for the owner's local, not yet pushed V8__institutional_13f.sql; V9 is the Pick Report snapshot.
ALTER TABLE scan_run ADD COLUMN insufficient_data_count INTEGER NOT NULL DEFAULT 0;
ALTER TABLE scan_run ADD COLUMN insufficient_data_top_reason VARCHAR(500);
ALTER TABLE scan_run ADD COLUMN insufficient_data_top_count INTEGER NOT NULL DEFAULT 0;
