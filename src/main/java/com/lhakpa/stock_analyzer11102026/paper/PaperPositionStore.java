package com.lhakpa.stock_analyzer11102026.paper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** JDBC access to the paper-position ledger. Portable across H2 and PostgreSQL. */
public class PaperPositionStore {

    private final JdbcTemplate jdbc;

    public PaperPositionStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public PaperPosition open(String symbol, double shares, LocalDate entryDate, double entryPrice,
                              double stopPrice, String source) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO paper_position (symbol, shares, entry_date, entry_price, stop_price, source, "
                            + "status, created_at) VALUES (?, ?, ?, ?, ?, ?, 'OPEN', ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, symbol);
            ps.setDouble(2, shares);
            ps.setDate(3, Date.valueOf(entryDate));
            ps.setDouble(4, entryPrice);
            ps.setDouble(5, stopPrice);
            ps.setString(6, source);
            ps.setTimestamp(7, Timestamp.from(Instant.now()));
            return ps;
        }, kh);
        Object key = Objects.requireNonNull(kh.getKeys()).entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase("id"))
                .findFirst().orElseThrow().getValue();
        long id = ((Number) key).longValue();
        return new PaperPosition(id, symbol, shares, entryDate, entryPrice, stopPrice, source, "OPEN",
                null, null, null, null, null, null, Instant.now(), null);
    }

    public Optional<PaperPosition> find(long id) {
        List<PaperPosition> r = jdbc.query(
                "SELECT * FROM paper_position WHERE id = ?", this::map, id);
        return r.stream().findFirst();
    }

    public List<PaperPosition> list() {
        return jdbc.query("SELECT * FROM paper_position ORDER BY created_at DESC", this::map);
    }

    public List<PaperPosition> listOpen() {
        return jdbc.query("SELECT * FROM paper_position WHERE status = 'OPEN' ORDER BY created_at", this::map);
    }

    /** Closes the position only if it is still OPEN, so two exits can never both apply; false when already closed. */
    public boolean close(long id, LocalDate exitDate, double exitPrice, String reason) {
        return jdbc.update("UPDATE paper_position SET status = 'CLOSED', exit_date = ?, exit_price = ?, exit_reason = ?, "
                        + "closed_at = ? WHERE id = ? AND status = 'OPEN'",
                Date.valueOf(exitDate), exitPrice, reason, Timestamp.from(Instant.now()), id) > 0;
    }

    private PaperPosition map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        Date ed = rs.getDate("exit_date");
        double ep = rs.getDouble("exit_price");
        boolean epNull = rs.wasNull();
        return new PaperPosition(rs.getLong("id"), rs.getString("symbol"), rs.getDouble("shares"),
                rs.getDate("entry_date").toLocalDate(), rs.getDouble("entry_price"), rs.getDouble("stop_price"),
                rs.getString("source"), rs.getString("status"),
                ed == null ? null : ed.toLocalDate(), epNull ? null : ep,
                rs.getString("exit_reason"), null, null, null,
                rs.getTimestamp("created_at").toInstant(), null);
    }
}
