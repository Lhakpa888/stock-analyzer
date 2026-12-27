package com.lhakpa.stock_analyzer11102026.application;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

/** Thin JdbcTemplate wrapper for {@code scan_pick_report}: one JSON snapshot per scan run and ticker. */
public class PickReportStore {

    private final JdbcTemplate jdbc;

    public PickReportStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void save(long scanRunId, String ticker, String json, Instant createdAt) {
        jdbc.update("INSERT INTO scan_pick_report (scan_run_id, ticker, report_json, created_at) VALUES (?, ?, ?, ?)",
                scanRunId, ticker, json, Timestamp.from(createdAt));
    }

    public Optional<String> find(long scanRunId, String ticker) {
        return jdbc.query("SELECT report_json FROM scan_pick_report WHERE scan_run_id = ? AND ticker = ?",
                (rs, i) -> rs.getString(1), scanRunId, ticker).stream().findFirst();
    }
}
