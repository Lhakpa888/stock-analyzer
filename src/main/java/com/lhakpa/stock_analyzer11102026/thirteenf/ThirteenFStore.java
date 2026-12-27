package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.thirteenf.HoldingsCalculator.StoredFiling;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.FilingRef;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.Holding;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** JDBC access to tracked managers, 13F filings/holdings and the CUSIP→ticker cache (H2 + PostgreSQL). */
public class ThirteenFStore {

    public record Manager(String cik, String name, boolean active, Instant addedAt, Instant lastLoadedAt,
                          String lastError) { }

    private final JdbcTemplate jdbc;

    public ThirteenFStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── managers ──────────────────────────────────────────────────────────────

    public List<Manager> managers() {
        return jdbc.query("SELECT * FROM institutional_manager ORDER BY name", ThirteenFStore::mapManager);
    }

    public Optional<Manager> manager(String cik) {
        return jdbc.query("SELECT * FROM institutional_manager WHERE cik = ?", ThirteenFStore::mapManager, cik)
                .stream().findFirst();
    }

    /** @throws DuplicateKeyException when the CIK is already tracked */
    public void addManager(String cik, String name, Instant now) {
        jdbc.update("INSERT INTO institutional_manager (cik, name, added_at) VALUES (?, ?, ?)",
                cik, name, Timestamp.from(now));
    }

    /** Stops tracking; stored filings are kept (harmless, and reused if the manager is re-added). */
    public boolean removeManager(String cik) {
        return jdbc.update("DELETE FROM institutional_manager WHERE cik = ?", cik) > 0;
    }

    public void markLoaded(String cik, Instant now) {
        jdbc.update("UPDATE institutional_manager SET last_loaded_at = ?, last_error = NULL WHERE cik = ?",
                Timestamp.from(now), cik);
    }

    public void markError(String cik, String error, Instant now) {
        String msg = error == null ? "unknown error" : error.length() > 500 ? error.substring(0, 500) : error;
        jdbc.update("UPDATE institutional_manager SET last_error = ? WHERE cik = ?", msg, cik);
    }

    // ── filings ───────────────────────────────────────────────────────────────

    public Set<String> accessions(String cik) {
        return new LinkedHashSet<>(jdbc.queryForList(
                "SELECT accession FROM filing_13f WHERE cik = ? ORDER BY filed_at DESC", String.class, cik));
    }

    /**
     * Holdings first, then the filing row: a filing row therefore means "completely loaded", and
     * a crash mid-way leaves only holdings rows that the next attempt replaces.
     */
    public void saveFiling(String cik, FilingRef ref, String amendmentType, List<Holding> holdings, Instant now) {
        jdbc.update("DELETE FROM holding_13f WHERE accession = ?", ref.accession());
        jdbc.update("DELETE FROM filing_13f WHERE accession = ?", ref.accession());
        jdbc.batchUpdate("INSERT INTO holding_13f (accession, cusip, issuer, title_of_class, shares, value_usd) "
                        + "VALUES (?, ?, ?, ?, ?, ?)", holdings, 500, (ps, h) -> {
                    ps.setString(1, ref.accession());
                    ps.setString(2, h.cusip());
                    ps.setString(3, cut(h.issuer(), 200));
                    ps.setString(4, cut(h.titleOfClass(), 100));
                    ps.setLong(5, h.shares());
                    ps.setLong(6, h.valueUsd());
                });
        long total = holdings.stream().mapToLong(Holding::valueUsd).sum();
        jdbc.update("INSERT INTO filing_13f (accession, cik, form_type, period_of_report, filed_at, amendment_type, "
                        + "total_value_usd, holdings_count, loaded_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                ref.accession(), cik, ref.form(), Date.valueOf(ref.periodOfReport()), Date.valueOf(ref.filingDate()),
                amendmentType, total, holdings.size(), Timestamp.from(now));
    }

    /** All completely loaded filings of a manager, with their holdings. */
    public List<StoredFiling> filings(String cik) {
        Map<String, List<Holding>> rows = new HashMap<>();
        jdbc.query("SELECT h.* FROM holding_13f h JOIN filing_13f f ON f.accession = h.accession WHERE f.cik = ?",
                rs -> {
                    rows.computeIfAbsent(rs.getString("accession"), k -> new ArrayList<>()).add(new Holding(
                            rs.getString("cusip"), rs.getString("issuer"), rs.getString("title_of_class"),
                            rs.getLong("shares"), rs.getLong("value_usd")));
                }, cik);
        return jdbc.query("SELECT * FROM filing_13f WHERE cik = ? ORDER BY filed_at, accession", (rs, i) ->
                new StoredFiling(rs.getString("accession"), rs.getDate("period_of_report").toLocalDate(),
                        rs.getDate("filed_at").toLocalDate(), rs.getString("amendment_type"),
                        List.copyOf(rows.getOrDefault(rs.getString("accession"), List.of()))), cik);
    }

    // ── CUSIP → ticker cache ──────────────────────────────────────────────────

    /** CUSIPs held in any stored filing that were never looked up, or not found before {@code retryNotFoundBefore}. */
    public List<String> cusipsNeedingLookup(Instant retryNotFoundBefore) {
        return jdbc.queryForList("SELECT DISTINCT h.cusip FROM holding_13f h LEFT JOIN cusip_map m ON m.cusip = h.cusip "
                        + "WHERE m.cusip IS NULL OR (m.ticker IS NULL AND m.looked_up_at < ?) ORDER BY h.cusip",
                String.class, Timestamp.from(retryNotFoundBefore));
    }

    public void saveMappings(Collection<CusipMapper.Mapping> mappings, Instant now) {
        for (CusipMapper.Mapping m : mappings) {
            jdbc.update("DELETE FROM cusip_map WHERE cusip = ?", m.cusip());
            jdbc.update("INSERT INTO cusip_map (cusip, ticker, name, exch_code, security_type, looked_up_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?)", m.cusip(), cut(m.ticker(), 16), cut(m.name(), 200),
                    cut(m.exchCode(), 8), cut(m.securityType(), 40), Timestamp.from(now));
        }
    }

    public List<String> cusipsForTicker(String ticker) {
        return jdbc.queryForList("SELECT cusip FROM cusip_map WHERE ticker = ? ORDER BY cusip", String.class,
                ticker.trim().toUpperCase(Locale.ROOT));
    }

    /** cusip → ticker for the mapped ones among {@code cusips}. */
    public Map<String, String> tickers(Collection<String> cusips) {
        Map<String, String> out = new LinkedHashMap<>();
        if (cusips.isEmpty()) {
            return out;
        }
        String in = String.join(",", java.util.Collections.nCopies(cusips.size(), "?"));
        jdbc.query("SELECT cusip, ticker FROM cusip_map WHERE ticker IS NOT NULL AND cusip IN (" + in + ")",
                rs -> { out.put(rs.getString(1), rs.getString(2)); }, cusips.toArray());
        return out;
    }

    private static Manager mapManager(ResultSet rs, int i) throws SQLException {
        Timestamp loaded = rs.getTimestamp("last_loaded_at");
        return new Manager(rs.getString("cik"), rs.getString("name"), rs.getBoolean("active"),
                rs.getTimestamp("added_at").toInstant(), loaded == null ? null : loaded.toInstant(),
                rs.getString("last_error"));
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
