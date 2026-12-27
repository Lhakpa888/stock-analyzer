-- Pick Report: the full analysis a scan saw for each saved candidate (report, ~300 daily bars, benchmark
-- closes, recent quarters) as one JSON document, so the report shows that day's data without re-running.
-- V9 rather than V8: the owner's local tree has an uncommitted V8__institutional_13f.sql.
CREATE TABLE scan_pick_report (
    scan_run_id BIGINT      NOT NULL REFERENCES scan_run (id) ON DELETE CASCADE,
    ticker      VARCHAR(16) NOT NULL,
    report_json TEXT        NOT NULL,
    created_at  TIMESTAMP   NOT NULL,
    PRIMARY KEY (scan_run_id, ticker)
);
