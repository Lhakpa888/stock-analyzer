package com.lhakpa.stock_analyzer11102026.ingestion;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** JDBC access to stored daily bars and per-symbol ingestion checkpoints. Portable across H2 and PostgreSQL. */
public class PriceBarStore {

    public static final String ADJUSTMENT = "all";

    public record Checkpoint(String symbol, LocalDate lastBarDate, int barCount, String lastOutcome,
                             Instant lastSuccessAt, Instant lastAttemptAt, String lastError) { }

    private final JdbcTemplate jdbc;

    public PriceBarStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<PriceBar> load(String symbol, LocalDate from, LocalDate to) {
        LocalDate lo = from.isBefore(LocalDate.of(1900, 1, 1)) ? LocalDate.of(1900, 1, 1) : from;
        LocalDate hi = to.isAfter(LocalDate.of(9999, 1, 1)) ? LocalDate.of(9999, 1, 1) : to;
        return jdbc.query("SELECT trade_date, open_price, high_price, low_price, close_price, volume FROM price_bar "
                        + "WHERE symbol = ? AND trade_date BETWEEN ? AND ? ORDER BY trade_date",
                (rs, i) -> new PriceBar(rs.getDate(1).toLocalDate(), rs.getDouble(2), rs.getDouble(3),
                        rs.getDouble(4), rs.getDouble(5), rs.getLong(6)),
                symbol, Date.valueOf(lo), Date.valueOf(hi));
    }

    /** All stored series with bars in [from, to], keyed by symbol, each oldest first. */
    public Map<String, List<PriceBar>> loadAll(LocalDate from, LocalDate to) {
        Map<String, List<PriceBar>> out = new LinkedHashMap<>();
        jdbc.query("SELECT symbol, trade_date, open_price, high_price, low_price, close_price, volume FROM price_bar "
                        + "WHERE trade_date BETWEEN ? AND ? ORDER BY symbol, trade_date",
                (RowCallbackHandler) rs -> out.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                        .add(new PriceBar(rs.getDate(2).toLocalDate(), rs.getDouble(3), rs.getDouble(4),
                                rs.getDouble(5), rs.getDouble(6), rs.getLong(7))),
                Date.valueOf(from), Date.valueOf(to));
        return out;
    }

    public List<String> symbols() {
        return jdbc.queryForList("SELECT DISTINCT symbol FROM price_bar ORDER BY symbol", String.class);
    }

    public Optional<LocalDate> latestTradeDate() {
        Date d = jdbc.queryForObject("SELECT MAX(trade_date) FROM price_bar", Date.class);
        return Optional.ofNullable(d).map(Date::toLocalDate);
    }

    public int count(String symbol) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM price_bar WHERE symbol = ?", Integer.class, symbol);
        return n == null ? 0 : n;
    }

    public void insert(String symbol, List<PriceBar> bars, String provider, String feed, Instant ingestedAt) {
        Timestamp ts = Timestamp.from(ingestedAt);
        jdbc.batchUpdate("INSERT INTO price_bar (symbol, trade_date, open_price, high_price, low_price, close_price, "
                        + "volume, adjustment, provider, feed, ingested_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                bars, 500, (ps, b) -> {
                    ps.setString(1, symbol);
                    ps.setDate(2, Date.valueOf(b.date()));
                    ps.setDouble(3, b.open());
                    ps.setDouble(4, b.high());
                    ps.setDouble(5, b.low());
                    ps.setDouble(6, b.close());
                    ps.setLong(7, b.volume());
                    ps.setString(8, ADJUSTMENT);
                    ps.setString(9, provider);
                    ps.setString(10, feed);
                    ps.setTimestamp(11, ts);
                });
    }

    public void deleteSymbol(String symbol) {
        jdbc.update("DELETE FROM price_bar WHERE symbol = ?", symbol);
    }

    public Optional<Checkpoint> checkpoint(String symbol) {
        return jdbc.query("SELECT symbol, last_bar_date, bar_count, last_outcome, last_success_at, last_attempt_at, "
                        + "last_error FROM ingestion_checkpoint WHERE symbol = ?",
                (rs, i) -> new Checkpoint(rs.getString(1),
                        rs.getDate(2) == null ? null : rs.getDate(2).toLocalDate(), rs.getInt(3), rs.getString(4),
                        rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant(),
                        rs.getTimestamp(6).toInstant(), rs.getString(7)), symbol).stream().findFirst();
    }

    public List<Checkpoint> checkpoints() {
        return jdbc.query("SELECT symbol, last_bar_date, bar_count, last_outcome, last_success_at, last_attempt_at, "
                        + "last_error FROM ingestion_checkpoint ORDER BY symbol",
                (rs, i) -> new Checkpoint(rs.getString(1),
                        rs.getDate(2) == null ? null : rs.getDate(2).toLocalDate(), rs.getInt(3), rs.getString(4),
                        rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant(),
                        rs.getTimestamp(6).toInstant(), rs.getString(7)));
    }

    public void recordSuccess(String symbol, LocalDate lastBarDate, int barCount, String outcome, Instant at) {
        Timestamp ts = Timestamp.from(at);
        Date last = lastBarDate == null ? null : Date.valueOf(lastBarDate);
        int updated = jdbc.update("UPDATE ingestion_checkpoint SET last_bar_date = ?, bar_count = ?, last_outcome = ?, "
                + "last_success_at = ?, last_attempt_at = ?, last_error = NULL WHERE symbol = ?",
                last, barCount, outcome, ts, ts, symbol);
        if (updated == 0) {
            jdbc.update("INSERT INTO ingestion_checkpoint (symbol, last_bar_date, bar_count, last_outcome, "
                    + "last_success_at, last_attempt_at, last_error) VALUES (?, ?, ?, ?, ?, ?, NULL)",
                    symbol, last, barCount, outcome, ts, ts);
        }
    }

    /** Records a failed attempt; the last successful bar date is deliberately left unchanged. */
    public void recordFailure(String symbol, Instant at, String error) {
        Timestamp ts = Timestamp.from(at);
        String msg = error == null ? "unknown error" : error.length() > 1000 ? error.substring(0, 1000) : error;
        int updated = jdbc.update("UPDATE ingestion_checkpoint SET last_outcome = 'FAILED', last_attempt_at = ?, "
                + "last_error = ? WHERE symbol = ?", ts, msg, symbol);
        if (updated == 0) {
            jdbc.update("INSERT INTO ingestion_checkpoint (symbol, last_bar_date, bar_count, last_outcome, "
                    + "last_success_at, last_attempt_at, last_error) VALUES (?, NULL, 0, 'FAILED', NULL, ?, ?)",
                    symbol, ts, msg);
        }
    }

    /** Per-symbol data coverage without loading bars: bar count and date span. */
    public record SymbolStats(String symbol, int barCount, LocalDate first, LocalDate last) { }

    /** One SQL pass over price_bar grouped by symbol — used for universe coverage accounting. */
    public Map<String, SymbolStats> symbolStats() {
        Map<String, SymbolStats> out = new LinkedHashMap<>();
        jdbc.query("SELECT symbol, COUNT(*), MIN(trade_date), MAX(trade_date) FROM price_bar GROUP BY symbol",
                rs -> {
                    Date f = rs.getDate(3);
                    Date l = rs.getDate(4);
                    out.put(rs.getString(1), new SymbolStats(rs.getString(1), rs.getInt(2),
                            f == null ? null : f.toLocalDate(), l == null ? null : l.toLocalDate()));
                });
        return out;
    }

    /** Average close × volume over each symbol's latest {@code lastBars} stored bars, in one SQL pass. */
    public Map<String, Double> avgDollarVolumes(int lastBars) {
        Map<String, Double> out = new LinkedHashMap<>();
        jdbc.query("SELECT symbol, AVG(close_price * volume) FROM (SELECT symbol, close_price, volume, "
                        + "ROW_NUMBER() OVER (PARTITION BY symbol ORDER BY trade_date DESC) AS rn FROM price_bar) r "
                        + "WHERE rn <= ? GROUP BY symbol",
                (RowCallbackHandler) rs -> out.put(rs.getString(1), rs.getDouble(2)), lastBars);
        return out;
    }
}
