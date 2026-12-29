package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Kind;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Status;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** JDBC access to reviewed orders. Portable across H2 and PostgreSQL. */
public class TradeOrderStore {

    private static final int MAX_MESSAGE = 1000;

    private final JdbcTemplate jdbc;

    public TradeOrderStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Saves a review with a new unique client order ID. */
    TradeOrder insert(TradingMode mode, Kind kind, String symbol, long shares, BigDecimal price, BigDecimal stopPrice,
                      Instant now) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            // explicit key column: on PostgreSQL a bare RETURN_GENERATED_KEYS returns the whole row
            PreparedStatement ps = con.prepareStatement("INSERT INTO trade_order (client_order_id, mode, kind, symbol, "
                    + "shares, price, stop_price, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setString(1, "stock-app-" + UUID.randomUUID());
            ps.setString(2, mode.name());
            ps.setString(3, kind.name());
            ps.setString(4, symbol);
            ps.setLong(5, shares);
            ps.setBigDecimal(6, price);
            ps.setBigDecimal(7, stopPrice);
            ps.setString(8, Status.REVIEWED.name());
            ps.setTimestamp(9, Timestamp.from(now));
            ps.setTimestamp(10, Timestamp.from(now));
            return ps;
        }, kh);
        return get(Objects.requireNonNull(kh.getKey()).longValue());
    }

    Optional<TradeOrder> find(long id) {
        return jdbc.query("SELECT * FROM trade_order WHERE id = ?", TradeOrderStore::map, id).stream().findFirst();
    }

    /** Takes a review for placing. Only one caller can ever win, so one review becomes at most one order. */
    boolean claim(long id, Instant now) {
        return jdbc.update("UPDATE trade_order SET status = 'SUBMITTING', updated_at = ? "
                + "WHERE id = ? AND status = 'REVIEWED'", Timestamp.from(now), id) == 1;
    }

    TradeOrder finish(long id, Status status, String alpacaOrderId, String message, Instant now) {
        String text = message != null && message.length() > MAX_MESSAGE ? message.substring(0, MAX_MESSAGE) : message;
        jdbc.update("UPDATE trade_order SET status = ?, alpaca_order_id = COALESCE(?, alpaca_order_id), message = ?, "
                + "updated_at = ? WHERE id = ?", status.name(), alpacaOrderId, text, Timestamp.from(now), id);
        return get(id);
    }

    TradeOrder changeShares(long id, long shares) {
        jdbc.update("UPDATE trade_order SET shares = ? WHERE id = ?", shares, id);
        return get(id);
    }

    /**
     * Orders whose outcome at Alpaca is not known yet, oldest first. One still marked SUBMITTING counts too: the
     * database may have failed right after it was sent.
     *
     * @param exceptId the order being placed now, or 0
     */
    List<TradeOrder> unresolved(TradingMode mode, long exceptId) {
        return jdbc.query("SELECT * FROM trade_order WHERE mode = ? AND status IN ('UNKNOWN', 'SUBMITTING') AND id <> ? "
                + "ORDER BY id", TradeOrderStore::map, mode.name(), exceptId);
    }

    /** Orders that are unclear, then the latest that were not placed, newest first. */
    List<TradeOrder> problems(TradingMode mode) {
        return jdbc.query("SELECT * FROM trade_order WHERE mode = ? "
                + "AND status IN ('UNKNOWN', 'SUBMITTING', 'REJECTED', 'NOT_SENT') "
                + "ORDER BY CASE WHEN status IN ('UNKNOWN', 'SUBMITTING') THEN 0 ELSE 1 END, id DESC LIMIT 20",
                TradeOrderStore::map, mode.name());
    }

    /** At startup: an order being placed when the app stopped may or may not have reached Alpaca. */
    public void markInterrupted(Instant now) {
        jdbc.update("UPDATE trade_order SET status = 'UNKNOWN', message = ?, updated_at = ? WHERE status = 'SUBMITTING'",
                "The app closed while this order was being placed.", Timestamp.from(now));
    }

    private TradeOrder get(long id) {
        return find(id).orElseThrow(() -> new IllegalStateException("trade_order " + id + " is missing"));
    }

    private static TradeOrder map(ResultSet rs, int i) throws SQLException {
        return new TradeOrder(rs.getLong("id"), rs.getString("client_order_id"),
                TradingMode.valueOf(rs.getString("mode")), Kind.valueOf(rs.getString("kind")), rs.getString("symbol"),
                rs.getLong("shares"), rs.getBigDecimal("price"), rs.getBigDecimal("stop_price"),
                Status.valueOf(rs.getString("status")), rs.getString("alpaca_order_id"), rs.getString("message"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }
}
