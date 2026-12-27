package com.lhakpa.stock_analyzer11102026.watchlist;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** JDBC access to the watchlist and its alerts. Portable across H2 and PostgreSQL. */
public class WatchlistStore {

    private final JdbcTemplate jdbc;

    public WatchlistStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @throws DuplicateKeyException when the symbol is already on the watchlist */
    public WatchlistItem insert(String symbol, Double stopLevel, Instant now) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            // explicit key column: on PostgreSQL a bare RETURN_GENERATED_KEYS returns the whole row
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO watchlist_item (symbol, stop_level, added_at) VALUES (?, ?, ?)",
                    new String[]{"id"});
            ps.setString(1, symbol);
            if (stopLevel == null) {
                ps.setNull(2, Types.DOUBLE);
            } else {
                ps.setDouble(2, stopLevel);
            }
            ps.setTimestamp(3, Timestamp.from(now));
            return ps;
        }, kh);
        long id = Objects.requireNonNull(kh.getKey()).longValue();
        return new WatchlistItem(id, symbol, stopLevel, null, false, null, null, null, null, null, now, null);
    }

    public Optional<WatchlistItem> find(String symbol) {
        return jdbc.query("SELECT * FROM watchlist_item WHERE symbol = ?", WatchlistStore::mapItem, symbol)
                .stream().findFirst();
    }

    public List<WatchlistItem> list() {
        return jdbc.query("SELECT * FROM watchlist_item ORDER BY symbol", WatchlistStore::mapItem);
    }

    public boolean delete(String symbol) {
        return jdbc.update("DELETE FROM watchlist_item WHERE symbol = ?", symbol) > 0;
    }

    /** Store what a successful check saw; clears any previous error. */
    public void recordCheck(long id, String state, boolean breakout, LocalDate date, double close, Double entry,
                            LocalDate stopHitOn, Instant at) {
        jdbc.update("UPDATE watchlist_item SET last_state = ?, last_breakout = ?, last_checked_date = ?, "
                        + "last_close = ?, last_entry = ?, stop_hit_on = ?, last_error = NULL, checked_at = ? "
                        + "WHERE id = ?",
                state, breakout, Date.valueOf(date), close, entry,
                stopHitOn == null ? null : Date.valueOf(stopHitOn), Timestamp.from(at), id);
    }

    /** Re-bases the saved stop after the price history was re-adjusted (split or dividend). */
    public void updateStop(long id, double stopLevel) {
        jdbc.update("UPDATE watchlist_item SET stop_level = ? WHERE id = ?", stopLevel, id);
    }

    /** Record a failed check; the last successful state is left untouched. */
    public void recordError(long id, String error, Instant at) {
        String msg = error == null ? "unknown error" : error.length() > 500 ? error.substring(0, 500) : error;
        jdbc.update("UPDATE watchlist_item SET last_error = ?, checked_at = ? WHERE id = ?",
                msg, Timestamp.from(at), id);
    }

    /** @return false when this symbol/type/day alert already exists (enforced by a unique constraint) */
    public boolean addAlert(String symbol, String type, LocalDate date, String message, Instant now) {
        try {
            jdbc.update("INSERT INTO watchlist_alert (symbol, alert_type, trading_date, message, created_at) "
                    + "VALUES (?, ?, ?, ?, ?)", symbol, type, Date.valueOf(date), message, Timestamp.from(now));
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /** Newest first. */
    public List<WatchlistAlert> alerts(boolean unreadOnly) {
        return jdbc.query("SELECT * FROM watchlist_alert" + (unreadOnly ? " WHERE read_at IS NULL" : "")
                + " ORDER BY created_at DESC, id DESC", WatchlistStore::mapAlert);
    }

    public boolean markRead(long id, Instant at) {
        return jdbc.update("UPDATE watchlist_alert SET read_at = COALESCE(read_at, ?) WHERE id = ?",
                Timestamp.from(at), id) > 0;
    }

    public int markAllRead(Instant at) {
        return jdbc.update("UPDATE watchlist_alert SET read_at = ? WHERE read_at IS NULL", Timestamp.from(at));
    }

    private static WatchlistItem mapItem(ResultSet rs, int i) throws SQLException {
        return new WatchlistItem(rs.getLong("id"), rs.getString("symbol"),
                nullableDouble(rs, "stop_level"), rs.getString("last_state"), rs.getBoolean("last_breakout"),
                localDate(rs, "last_checked_date"), nullableDouble(rs, "last_close"),
                nullableDouble(rs, "last_entry"), localDate(rs, "stop_hit_on"), rs.getString("last_error"),
                rs.getTimestamp("added_at").toInstant(), instant(rs, "checked_at"));
    }

    private static WatchlistAlert mapAlert(ResultSet rs, int i) throws SQLException {
        return new WatchlistAlert(rs.getLong("id"), rs.getString("symbol"), rs.getString("alert_type"),
                rs.getDate("trading_date").toLocalDate(), rs.getString("message"),
                rs.getTimestamp("created_at").toInstant(), instant(rs, "read_at"));
    }

    private static Double nullableDouble(ResultSet rs, String col) throws SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    private static LocalDate localDate(ResultSet rs, String col) throws SQLException {
        Date d = rs.getDate(col);
        return d == null ? null : d.toLocalDate();
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }
}
