package com.lhakpa.stock_analyzer11102026.universe;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** JDBC persistence for the symbol master, index constituents, and universe refresh log. */
public class SymbolMasterStore {

    private final JdbcTemplate jdbc;

    public SymbolMasterStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void upsertAll(List<SymbolMaster> rows) {
        int[][] updatedBatches = jdbc.batchUpdate("""
                UPDATE symbol_master SET name=?, asset_type=?, listing_exchange=?, market_category=?,
                       active=?, source=?, updated_at=? WHERE symbol=?
                """, rows, 500, (ps, m) -> {
            ps.setString(1, m.name());
            ps.setString(2, m.assetType().name());
            ps.setString(3, m.listingExchange());
            ps.setString(4, m.marketCategory());
            ps.setBoolean(5, m.active());
            ps.setString(6, m.source());
            ps.setTimestamp(7, Timestamp.from(m.updatedAt()));
            ps.setString(8, m.symbol());
        });
        List<SymbolMaster> inserts = new java.util.ArrayList<>();
        int row = 0;
        for (int[] batch : updatedBatches) {
            for (int u : batch) {
                if (u == 0) {
                    inserts.add(rows.get(row));
                }
                row++;
            }
        }
        jdbc.batchUpdate("""
                INSERT INTO symbol_master (symbol, name, asset_type, listing_exchange, market_category,
                                           active, source, updated_at)
                VALUES (?,?,?,?,?,?,?,?)
                """, inserts, 500, (ps, m) -> {
            ps.setString(1, m.symbol());
            ps.setString(2, m.name());
            ps.setString(3, m.assetType().name());
            ps.setString(4, m.listingExchange());
            ps.setString(5, m.marketCategory());
            ps.setBoolean(6, m.active());
            ps.setString(7, m.source());
            ps.setTimestamp(8, Timestamp.from(m.updatedAt()));
        });
    }

    /** Marks symbols absent from the latest directory as inactive. Returns rows deactivated. */
    public int deactivateMissing(String source, List<String> presentSymbols, Instant at) {
        if (presentSymbols.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(presentSymbols.size(), "?"));
        Object[] args = new Object[presentSymbols.size() + 2];
        args[0] = Timestamp.from(at);
        args[1] = source;
        System.arraycopy(presentSymbols.toArray(), 0, args, 2, presentSymbols.size());
        return jdbc.update("UPDATE symbol_master SET active = false, updated_at = ? WHERE source = ? "
                + "AND symbol NOT IN (" + placeholders + ")", args);
    }

    /** Upserts constituents for one index; symbols absent get removed_date set. Returns added count. */
    public int reconcileConstituents(String indexName, List<String> symbols, LocalDate seenDate, String source) {
        int added = 0;
        for (String s : symbols) {
            int updated = jdbc.update(
                    "UPDATE index_constituent SET removed_date = NULL, source = ? "
                            + "WHERE index_name = ? AND symbol = ?",
                    source, indexName, s);
            if (updated == 0) {
                jdbc.update(
                        "INSERT INTO index_constituent (index_name, symbol, first_seen, removed_date, source) "
                                + "VALUES (?,?,?,NULL,?)",
                        indexName, s, Date.valueOf(seenDate), source);
                added++;
            }
        }
        // mark removed
        if (!symbols.isEmpty()) {
            String placeholders = String.join(",", java.util.Collections.nCopies(symbols.size(), "?"));
            Object[] args = new Object[symbols.size() + 2];
            args[0] = Date.valueOf(seenDate);
            args[1] = indexName;
            System.arraycopy(symbols.toArray(), 0, args, 2, symbols.size());
            jdbc.update("UPDATE index_constituent SET removed_date = ? WHERE index_name = ? "
                    + "AND removed_date IS NULL AND symbol NOT IN (" + placeholders + ")", args);
        }
        return added;
    }

    public List<String> indexSymbols(String indexName) {
        return jdbc.queryForList(
                "SELECT symbol FROM index_constituent WHERE index_name = ? AND removed_date IS NULL ORDER BY symbol",
                String.class, indexName);
    }

    public List<String> symbolsByType(SymbolMaster.AssetType type) {
        return jdbc.queryForList(
                "SELECT symbol FROM symbol_master WHERE asset_type = ? AND active = true ORDER BY symbol",
                String.class, type.name());
    }

    public List<String> nasdaqListed(SymbolMaster.AssetType type) {
        return jdbc.queryForList(
                "SELECT symbol FROM symbol_master WHERE listing_exchange = 'Q' AND asset_type = ? "
                        + "AND active = true ORDER BY symbol",
                String.class, type.name());
    }

    public Optional<SymbolMaster> find(String symbol) {
        List<SymbolMaster> r = jdbc.query("SELECT * FROM symbol_master WHERE symbol = ?",
                this::map, symbol);
        return r.stream().findFirst();
    }

    public int count(String whereClause, Object... args) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM symbol_master " + whereClause,
                Integer.class, args);
        return n == null ? 0 : n;
    }

    public int indexCount(String indexName) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM index_constituent WHERE index_name = ? AND removed_date IS NULL",
                Integer.class, indexName);
        return n == null ? 0 : n;
    }

    public void logRefresh(String source, int rows, String detail, Instant started, Instant finished) {
        jdbc.update("INSERT INTO universe_refresh (source, rows, detail, started_at, finished_at) "
                        + "VALUES (?,?,?,?,?)",
                source, rows, detail, Timestamp.from(started), Timestamp.from(finished));
    }

    public Instant lastRefresh(String source) {
        List<Timestamp> r = jdbc.queryForList(
                "SELECT finished_at FROM universe_refresh WHERE source = ? ORDER BY finished_at DESC LIMIT 1",
                Timestamp.class, source);
        return r.isEmpty() ? null : r.get(0).toInstant();
    }

    private SymbolMaster map(ResultSet rs, int i) throws SQLException {
        return new SymbolMaster(rs.getString("symbol"), rs.getString("name"),
                SymbolMaster.AssetType.valueOf(rs.getString("asset_type")),
                rs.getString("listing_exchange"), rs.getString("market_category"),
                rs.getBoolean("active"), rs.getString("source"),
                rs.getTimestamp("updated_at").toInstant());
    }
}
