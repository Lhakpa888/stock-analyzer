package com.lhakpa.stock_analyzer11102026.analysis.validation;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * JDBC persistence for validation jobs, per-symbol progress, and persisted
 * pattern events / bias samples. The symbol table plus the event/sample tables are the
 * resumability seam: a crashed job can resume because completed symbols' contributions
 * are durable — nothing is re-scanned.
 */
public class ValidationJobStore {

    private final JdbcTemplate jdbc;

    public ValidationJobStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── job rows ─────────────────────────────────────────────────────────────

    public record Job(long id, String kind, String universe, String symbols,
                      int totalSymbols, int doneSymbols, int failedSymbols, int skippedSymbols,
                      String params, String status, String result, String error,
                      Instant createdAt, Instant startedAt, Instant finishedAt) { }

    /** Generated-key insert (portable across H2 and PostgreSQL — no RETURNING clause). */
    public long createJob(String kind, String universe, String symbols, String params, Instant at) {
        org.springframework.jdbc.support.GeneratedKeyHolder kh =
                new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update(con -> {
            // Explicit key column: Postgres RETURN_GENERATED_KEYS returns the whole row
            // (breaking GeneratedKeyHolder.getKey()); naming the column returns only id.
            var ps = con.prepareStatement(
                    "INSERT INTO validation_job (kind, universe, symbols, params, created_at) "
                            + "VALUES (?,?,?,?,?)", new String[]{"id"});
            ps.setString(1, kind);
            ps.setString(2, universe);
            ps.setString(3, symbols);
            ps.setString(4, params);
            ps.setTimestamp(5, Timestamp.from(at));
            return ps;
        }, kh);
        return kh.getKey().longValue();
    }

    public Job job(long id) {
        return jdbc.query("SELECT * FROM validation_job WHERE id = ?", this::mapJob, id)
                .stream().findFirst().orElse(null);
    }

    public List<Job> jobs() {
        return jdbc.query("SELECT * FROM validation_job ORDER BY id DESC LIMIT 50", this::mapJob);
    }

    /** Active (not-yet-finished) job of the same kind — used for duplicate-submission reuse. */
    public Job activeJob(String kind, String params) {
        return jdbc.query("SELECT * FROM validation_job WHERE kind = ? AND params = ? "
                        + "AND status IN ('QUEUED','RUNNING') ORDER BY id DESC LIMIT 1",
                this::mapJob, kind, params).stream().findFirst().orElse(null);
    }

    public List<Job> jobsByStatus(String... statuses) {
        String ph = String.join(",", java.util.Collections.nCopies(statuses.length, "?"));
        return jdbc.query("SELECT * FROM validation_job WHERE status IN (" + ph + ") ORDER BY id",
                this::mapJob, (Object[]) statuses);
    }

    public boolean hasSymbolRows(long jobId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM validation_job_symbol WHERE job_id = ?", Integer.class, jobId);
        return n != null && n > 0;
    }

    public void deleteJob(long id) {
        jdbc.update("DELETE FROM validation_job WHERE id = ?", id); // cascades to symbol rows
    }

    /** Jobs left RUNNING by a crashed process are marked INTERRUPTED at startup — their
     *  worker thread is dead. QUEUED jobs are NOT touched here: they're undispatched work
     *  that {@code ValidationJobService} re-dispatches on boot. */
    public int interruptStale(Instant at) {
        return jdbc.update("UPDATE validation_job SET status = 'INTERRUPTED', finished_at = ? "
                + "WHERE status = 'RUNNING'", Timestamp.from(at));
    }

    /** Active-or-resumable job of the same kind+params — for duplicate-submission reuse. */
    public Job equivalentJob(String kind, String params) {
        return jdbc.query("SELECT * FROM validation_job WHERE kind = ? AND params = ? "
                        + "AND status IN ('QUEUED','RUNNING','INTERRUPTED','FAILED') "
                        + "ORDER BY id DESC LIMIT 1",
                this::mapJob, kind, params).stream().findFirst().orElse(null);
    }

    /** Atomic QUEUED→RUNNING claim: exactly one concurrent dispatcher wins; losers get
     *  false and must not run the job. Prevents duplicate processing on re-dispatch. */
    public boolean claim(long id, Instant at) {
        return jdbc.update("UPDATE validation_job SET status = 'RUNNING', started_at = ? "
                + "WHERE id = ? AND status = 'QUEUED'", Timestamp.from(at), id) == 1;
    }

    /** Conditional re-queue for resume: flips INTERRUPTED/FAILED → QUEUED atomically.
     *  No-ops on QUEUED (already awaiting dispatch) and cannot clobber RUNNING. */
    public int requeue(long id) {
        return jdbc.update("UPDATE validation_job SET status = 'QUEUED' WHERE id = ? "
                + "AND status IN ('INTERRUPTED','FAILED','QUEUED')", id);
    }

    public void setStatus(long id, String status, Instant at, boolean start, boolean finish) {
        if (start) {
            jdbc.update("UPDATE validation_job SET status = ?, started_at = ? WHERE id = ?",
                    status, Timestamp.from(at), id);
        } else if (finish) {
            jdbc.update("UPDATE validation_job SET status = ?, finished_at = ? WHERE id = ?",
                    status, Timestamp.from(at), id);
        } else {
            jdbc.update("UPDATE validation_job SET status = ? WHERE id = ?", status, id);
        }
    }

    public void finish(long id, String status, String resultJson, String error, Instant at) {
        jdbc.update("UPDATE validation_job SET status = ?, result = ?, error = ?, finished_at = ? "
                + "WHERE id = ?", status, resultJson, error, Timestamp.from(at), id);
    }

    /** Resume: FAILED symbols go back to PENDING for another attempt; DONE stays done. */
    public int resetFailed(long id, Instant at) {
        return jdbc.update("UPDATE validation_job_symbol SET status = 'PENDING', detail = NULL, "
                + "updated_at = ? WHERE job_id = ? AND status = 'FAILED'", Timestamp.from(at), id);
    }

    public void decrementFailed(long id, int n) {
        jdbc.update("UPDATE validation_job SET failed_symbols = GREATEST(0, failed_symbols - ?) "
                + "WHERE id = ?", n, id);
    }

    // ── per-symbol progress ──────────────────────────────────────────────────

    /** Portable upsert: update first, insert when absent (works on H2 and PostgreSQL). */
    public void insertSymbol(long jobId, String symbol, String status, String detail, Instant at) {
        int updated = jdbc.update("UPDATE validation_job_symbol SET status = ?, detail = ?, "
                        + "updated_at = ? WHERE job_id = ? AND symbol = ?",
                status, detail, Timestamp.from(at), jobId, symbol);
        if (updated == 0) {
            jdbc.update("INSERT INTO validation_job_symbol (job_id, symbol, status, detail, updated_at) "
                            + "VALUES (?,?,?,?,?)",
                    jobId, symbol, status, detail, Timestamp.from(at));
        }
    }

    /** Marks a symbol and re-derives the job counters — always consistent, even when a
     *  DONE/FAILED symbol is retried and re-marked on resume. */
    public void markSymbol(long jobId, String symbol, String status, String detail,
                           String payload, Instant at) {
        jdbc.update("UPDATE validation_job_symbol SET status = ?, detail = ?, payload = ?, "
                        + "updated_at = ? WHERE job_id = ? AND symbol = ?",
                status, detail, payload, Timestamp.from(at), jobId, symbol);
        jdbc.update("UPDATE validation_job SET "
                + "done_symbols = (SELECT COUNT(*) FROM validation_job_symbol WHERE job_id = ? AND status = 'DONE'), "
                + "failed_symbols = (SELECT COUNT(*) FROM validation_job_symbol WHERE job_id = ? AND status = 'FAILED'), "
                + "skipped_symbols = (SELECT COUNT(*) FROM validation_job_symbol WHERE job_id = ? AND status = 'SKIPPED') "
                + "WHERE id = ?", jobId, jobId, jobId, jobId);
    }

    /** Saves params resolved after submit (e.g. a default cutoff known only once missing history was downloaded). */
    public void updateParams(long jobId, String params) {
        jdbc.update("UPDATE validation_job SET params = ? WHERE id = ?", params, jobId);
    }

    public void setTotals(long jobId, int total, int skipped, Instant at) {
        jdbc.update("UPDATE validation_job SET total_symbols = ?, skipped_symbols = ? WHERE id = ?",
                total, skipped, jobId);
    }

    public List<String> symbolsByStatus(long jobId, String status) {
        return jdbc.queryForList(
                "SELECT symbol FROM validation_job_symbol WHERE job_id = ? AND status = ? "
                        + "ORDER BY symbol", String.class, jobId, status);
    }

    public Map<String, Integer> statusCounts(long jobId) {
        return jdbc.query("SELECT status, COUNT(*) FROM validation_job_symbol WHERE job_id = ? "
                        + "GROUP BY status",
                rs -> {
                    Map<String, Integer> m = new java.util.LinkedHashMap<>();
                    while (rs.next()) {
                        m.put(rs.getString(1), rs.getInt(2));
                    }
                    return m;
                }, jobId);
    }

    public List<String[]> skippedSymbols(long jobId) {
        return jdbc.query("SELECT symbol, detail FROM validation_job_symbol "
                        + "WHERE job_id = ? AND status = 'SKIPPED' ORDER BY symbol",
                (rs, i) -> new String[]{rs.getString(1), rs.getString(2)}, jobId);
    }

    public List<String[]> failedSymbols(long jobId) {
        return jdbc.query("SELECT symbol, detail FROM validation_job_symbol "
                        + "WHERE job_id = ? AND status = 'FAILED' ORDER BY symbol",
                (rs, i) -> new String[]{rs.getString(1), rs.getString(2)}, jobId);
    }

    /** Distinct symbols that produced >=1 counted pattern event (baselines excluded). */
    public int eventSymbolCount(long jobId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(DISTINCT symbol) FROM validation_event "
                + "WHERE job_id = ? AND pattern != '*BASELINE*'", Integer.class, jobId);
        return n == null ? 0 : n;
    }

    public List<String> payloads(long jobId) {
        return jdbc.queryForList("SELECT payload FROM validation_job_symbol "
                + "WHERE job_id = ? AND status = 'DONE' AND payload IS NOT NULL ORDER BY symbol",
                String.class, jobId);
    }

    // ── events / samples ─────────────────────────────────────────────────────

    public void insertEvents(long jobId, List<ValidationEvent> evs) {
        if (evs.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("INSERT INTO validation_event (job_id, symbol, event_date, pattern, "
                        + "direction, match_key, ctx, fwd5, fwd10, fwd21, fwd63, "
                        + "mae5, mae10, mae21, mae63, bench5, bench10, bench21, bench63) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                evs, 500, (ps, e) -> {
                    ps.setLong(1, jobId);
                    ps.setString(2, e.symbol());
                    ps.setDate(3, Date.valueOf(e.date()));
                    ps.setString(4, e.pattern());
                    ps.setString(5, e.direction());
                    ps.setString(6, e.matchKey());
                    ps.setString(7, e.packedCtx());
                    for (int k = 0; k < 4; k++) {
                        setD(ps, 8 + k, e.fwd()[k]);
                        setD(ps, 12 + k, e.mae()[k]);
                        setD(ps, 16 + k, e.bench()[k]);
                    }
                });
    }

    public void insertSamples(long jobId, List<ValidationSample> samples) {
        if (samples.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("INSERT INTO validation_sample (job_id, symbol, sample_date, seq, score, "
                        + "is_oos, factors, fwd5, fwd21, fwd63, mae5, mae21, mae63, "
                        + "bench5, bench21, bench63) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                samples, 500, (ps, s) -> {
                    ps.setLong(1, jobId);
                    ps.setString(2, s.symbol());
                    ps.setDate(3, Date.valueOf(s.date()));
                    ps.setInt(4, s.seq());
                    ps.setInt(5, s.score());
                    ps.setBoolean(6, s.oos());
                    ps.setString(7, s.packedFactors());
                    for (int k = 0; k < 3; k++) {
                        setD(ps, 8 + k, s.fwd()[k]);
                        setD(ps, 11 + k, s.mae()[k]);
                        setD(ps, 14 + k, s.bench()[k]);
                    }
                });
    }

    /** Stream persisted events into a consumer — no full materialization at scale. */
    public void streamEvents(long jobId, Consumer<ValidationEvent> sink) {
        jdbc.query("SELECT symbol, event_date, pattern, direction, match_key, ctx, "
                        + "fwd5, fwd10, fwd21, fwd63, mae5, mae10, mae21, mae63, "
                        + "bench5, bench10, bench21, bench63 FROM validation_event WHERE job_id = ?",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> sink.accept(mapEvent(rs)), jobId);
    }

    public void streamSamples(long jobId, Consumer<ValidationSample> sink) {
        jdbc.query("SELECT symbol, sample_date, seq, score, is_oos, factors, "
                        + "fwd5, fwd21, fwd63, mae5, mae21, mae63, bench5, bench21, bench63 "
                        + "FROM validation_sample WHERE job_id = ? ORDER BY symbol, seq",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> sink.accept(mapSample(rs)), jobId);
    }

    public void deleteEvents(long jobId) {
        jdbc.update("DELETE FROM validation_event WHERE job_id = ?", jobId);
    }

    public void deleteSamples(long jobId) {
        jdbc.update("DELETE FROM validation_sample WHERE job_id = ?", jobId);
    }

    /** Wipes one symbol's rows before a retry — prevents double-counting on resume. */
    public void deleteSymbolRows(long jobId, String symbol) {
        jdbc.update("DELETE FROM validation_event WHERE job_id = ? AND symbol = ?", jobId, symbol);
        jdbc.update("DELETE FROM validation_sample WHERE job_id = ? AND symbol = ?", jobId, symbol);
    }

    // ── mapping ──────────────────────────────────────────────────────────────

    private static void setD(java.sql.PreparedStatement ps, int idx, Double v) throws SQLException {
        if (v == null) {
            ps.setNull(idx, java.sql.Types.DOUBLE);
        } else {
            ps.setDouble(idx, v);
        }
    }

    private ValidationEvent mapEvent(ResultSet rs) throws SQLException {
        Double[] fwd = {d(rs, 7), d(rs, 8), d(rs, 9), d(rs, 10)};
        Double[] mae = {d(rs, 11), d(rs, 12), d(rs, 13), d(rs, 14)};
        Double[] bench = {d(rs, 15), d(rs, 16), d(rs, 17), d(rs, 18)};
        return new ValidationEvent(rs.getString(1), rs.getDate(2).toLocalDate(), rs.getString(3),
                rs.getString(4), rs.getString(5), ValidationEvent.unpackCtx(rs.getString(6)),
                fwd, mae, bench);
    }

    private ValidationSample mapSample(ResultSet rs) throws SQLException {
        Double[] fwd = {d(rs, 7), d(rs, 8), d(rs, 9)};
        Double[] mae = {d(rs, 10), d(rs, 11), d(rs, 12)};
        Double[] bench = {d(rs, 13), d(rs, 14), d(rs, 15)};
        return new ValidationSample(rs.getString(1), rs.getDate(2).toLocalDate(), rs.getInt(3),
                rs.getInt(4), rs.getBoolean(5), ValidationSample.unpackFactors(rs.getString(6)),
                fwd, mae, bench);
    }

    private static Double d(ResultSet rs, int i) throws SQLException {
        double v = rs.getDouble(i);
        return rs.wasNull() ? null : v;
    }

    private Job mapJob(ResultSet rs, int i) throws SQLException {
        Timestamp started = rs.getTimestamp("started_at");
        Timestamp finished = rs.getTimestamp("finished_at");
        return new Job(rs.getLong("id"), rs.getString("kind"), rs.getString("universe"),
                rs.getString("symbols"), rs.getInt("total_symbols"), rs.getInt("done_symbols"),
                rs.getInt("failed_symbols"), rs.getInt("skipped_symbols"), rs.getString("params"),
                rs.getString("status"), rs.getString("result"), rs.getString("error"),
                rs.getTimestamp("created_at").toInstant(),
                started == null ? null : started.toInstant(),
                finished == null ? null : finished.toInstant());
    }
}
