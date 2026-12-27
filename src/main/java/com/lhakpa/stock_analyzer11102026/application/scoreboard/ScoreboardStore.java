package com.lhakpa.stock_analyzer11102026.application.scoreboard;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.List;

/** Reads past Radar candidates for the scoreboard: COMPLETED scans in LIVE mode only, never DEMO or failed runs. */
public class ScoreboardStore {

    private final JdbcTemplate jdbc;

    public ScoreboardStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<PickScoreboard.Pick> picks() {
        return jdbc.query("""
                SELECT c.scan_run_id, c.ticker, c.as_of_date, c.state, c.can_slim_score, c.regime,
                       CASE WHEN p.ticker IS NULL THEN FALSE ELSE TRUE END AS has_report
                FROM scan_candidate c
                JOIN scan_run r ON r.id = c.scan_run_id
                LEFT JOIN scan_pick_report p ON p.scan_run_id = c.scan_run_id AND p.ticker = c.ticker
                WHERE r.status = 'COMPLETED' AND r.data_mode = 'LIVE' AND c.as_of_date IS NOT NULL
                ORDER BY c.as_of_date, c.scan_run_id, c.ticker
                """, (rs, i) -> new PickScoreboard.Pick(rs.getLong("scan_run_id"), rs.getString("ticker"),
                rs.getObject("as_of_date", LocalDate.class), rs.getString("state"), rs.getDouble("can_slim_score"),
                rs.getString("regime"), rs.getBoolean("has_report")));
    }

    /** Tickers on Radar (picks and "did not qualify") in COMPLETED LIVE scans dated on or after {@code since}. */
    public List<String> recentTickers(LocalDate since) {
        return jdbc.queryForList("""
                SELECT DISTINCT c.ticker
                FROM scan_candidate c
                JOIN scan_run r ON r.id = c.scan_run_id
                WHERE r.status = 'COMPLETED' AND r.data_mode = 'LIVE' AND c.as_of_date >= ?
                ORDER BY c.ticker
                """, String.class, since);
    }
}
