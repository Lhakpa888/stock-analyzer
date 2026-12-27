package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestEngine;
import com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestResult;
import com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestService;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceHistoryIngestionService;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Async orchestrator for broad-universe validation. A job resolves its universe, persists
 * per-symbol progress, scans symbols on a bounded worker pool, persists raw events/samples
 * (or backtest payloads) as it goes, then aggregates — so an interrupted job can
 * {@link #resume} without re-scanning completed symbols.
 *
 * <p>Bounded concurrency: each job occupies one worker scanning symbols sequentially —
 * deterministic progress and per-symbol failure isolation; the pool bounds concurrent jobs.</p>
 */
public class ValidationJobService {

    public enum Kind { PATTERNS, BIAS, BACKTEST }

    /** Launch parameters — serialized to the job's params column for resume fidelity. */
    public record JobRequest(
            String universe,                 // SP500|NASDAQ100|NASDAQ_ALL|NASDAQ_ETFS|ETFS|ALL|STORED|CUSTOM
            List<String> symbols,            // CUSTOM only
            LocalDate from, LocalDate to,
            String benchmark,                // e.g. SPY — excess returns + regime context
            LocalDate devCutoff,             // PATTERNS/BIAS: shared dev/OOS boundary (on/after = OOS)
            String strategy,                 // BACKTEST only
            Double costBps, Double slippageBps,
            String sizing,                   // ALL_IN | RISK_BASED
            Double riskPct,
            LocalDate oosFrom,               // BACKTEST: IS/OOS trade-date boundary
            Boolean ingest                   // fetch missing history via Alpaca before scanning
    ) {
        /** Copy with a resolved dev/OOS cutoff (PATTERNS and BIAS). */
        public JobRequest withDevCutoff(LocalDate cutoff) {
            return new JobRequest(universe, symbols, from, to, benchmark, cutoff, strategy,
                    costBps, slippageBps, sizing, riskPct, oosFrom, ingest);
        }

        /** Copy with a resolved IS/OOS trade-date boundary (BACKTEST). */
        public JobRequest withOosFrom(LocalDate cutoff) {
            return new JobRequest(universe, symbols, from, to, benchmark, devCutoff, strategy,
                    costBps, slippageBps, sizing, riskPct, cutoff, ingest);
        }
    }

    public record JobView(long id, String kind, String universe, String status,
                          int totalSymbols, int doneSymbols, int failedSymbols, int skippedSymbols,
                          Instant createdAt, Instant startedAt, Instant finishedAt,
                          Map<String, Integer> symbolStatus, String error) { }

    private final ValidationJobStore jobs;
    private final UniverseResolver resolver;
    private final PatternStudyService patterns;
    private final BiasValidationService bias;
    private final BacktestService backtests;
    private final PriceBarStore store;
    private final MarketRegimeAnalyzer regimeAnalyzer;
    private final List<String> benchmarks;
    private final PriceHistoryIngestionService ingestion;   // nullable (LIVE mode only)
    private final ObjectMapper json;
    private final Clock clock;
    private final ExecutorService pool;

    public ValidationJobService(ValidationJobStore jobs, UniverseResolver resolver,
                                PatternStudyService patterns, BiasValidationService bias,
                                BacktestService backtests, PriceBarStore store,
                                MarketRegimeAnalyzer regimeAnalyzer, List<String> benchmarks,
                                PriceHistoryIngestionService ingestion, ObjectMapper json,
                                Clock clock, int workers) {
        this.jobs = jobs;
        this.resolver = resolver;
        this.patterns = patterns;
        this.bias = bias;
        this.backtests = backtests;
        this.store = store;
        this.regimeAnalyzer = regimeAnalyzer;
        this.benchmarks = benchmarks;
        this.ingestion = ingestion;
        // Own copy with ISO-8601 dates ("2025-12-29"), never [y,m,d] arrays — results and params
        // are served verbatim to the UI. Reading still accepts both forms (older stored jobs).
        this.json = json.copy().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.clock = clock;
        this.pool = Executors.newFixedThreadPool(Math.max(1, workers), r -> {
            Thread t = new Thread(r, "validation-job");
            t.setDaemon(true);
            return t;
        });
        int n = jobs.interruptStale(Instant.now(clock));
        if (n > 0) {
            org.slf4j.LoggerFactory.getLogger(ValidationJobService.class)
                    .warn("Marked {} stale validation job(s) INTERRUPTED on startup", n);
        }
        // Re-dispatch QUEUED jobs — they're submits that never reached the worker pool
        // (e.g. app restarted mid-submit). INTERRUPTED jobs stay resumable, not auto-run.
        for (ValidationJobStore.Job j : jobs.jobsByStatus("QUEUED")) {
            try {
                JobRequest req = json.readValue(j.params(), JobRequest.class);
                int minBars = minBarsFor(Kind.valueOf(j.kind()));
                var coverage = resolver.resolve(req.universe(), req.symbols(), minBars,
                        req.from(), req.to()).coverage();
                pool.submit(() -> runJob(j.id(), Kind.valueOf(j.kind()), req, coverage));
            } catch (Exception e) {
                jobs.finish(j.id(), "FAILED", null,
                        "startup recovery failed: " + e.getMessage(), Instant.now(clock));
            }
        }
    }

    private static int minBarsFor(Kind kind) {
        return kind == Kind.PATTERNS ? UniverseResolver.MIN_BARS_PATTERN
                : kind == Kind.BIAS ? UniverseResolver.MIN_BARS_BIAS : 1;
    }

    // ── submit / resume ───────────────────────────────────────────────────────

    public JobView submit(Kind kind, JobRequest req) {
        int minBars = minBarsFor(kind);
        UniverseResolver.Resolution res =
                resolver.resolve(req.universe(), req.symbols(), minBars, req.from(), req.to());
        // Fix the dev/OOS cutoff once, at submit, and persist it with the params — resumes and
        // restarts then reuse the identical boundary even if stored data grows meanwhile.
        // Backtests get the same default as their held-out (oosFrom) boundary. When missing history
        // is downloaded first, the default comes from the downloaded data and is saved before scanning.
        JobRequest resolved = withDefaultCutoff(kind, req, res.coverage());
        boolean deferCutoff = downloadsFirst(req) && resolved != req;
        final JobRequest launch = deferCutoff ? req : resolved;

        Instant now = Instant.now(clock);
        String paramsJson = serialize(launch);

        // Duplicate submission: an identical job is reused — active jobs are returned as-is,
        // resumable ones are re-queued rather than creating a duplicate row. Jobs saved before
        // cutoffs were resolved at submit stored the request as given, so match that form too;
        // a download-first job saves its cutoff after downloading, so match today's resolved form.
        var existing = jobs.equivalentJob(kind.name(), paramsJson);
        if (existing == null && resolved != req) {
            existing = jobs.equivalentJob(kind.name(), serialize(deferCutoff ? resolved : req));
        }
        if (existing != null) {
            return "RUNNING".equals(existing.status()) ? toView(existing) : resume(existing.id());
        }

        long id;
        try {
            id = jobs.createJob(kind.name(), res.universe(),
                    String.join(",", res.eligible()), paramsJson, now);
        } catch (Exception e) {
            throw new IllegalStateException("Could not create validation job: " + e.getMessage(), e);
        }
        try {
            populateSymbols(id, res, downloadsFirst(launch), now);
        } catch (Exception e) {
            // Atomicity: never leave a half-populated orphan that can never execute
            jobs.deleteJob(id);
            throw new IllegalStateException("Could not populate validation job " + id
                    + " — cleaned up: " + e.getMessage(), e);
        }
        pool.submit(() -> runJob(id, kind, launch, res.coverage()));
        return view(id);
    }

    private String serialize(JobRequest req) {
        try {
            return json.writeValueAsString(req);
        } catch (Exception e) {
            throw new IllegalStateException("Could not serialize job request: " + e.getMessage(), e);
        }
    }

    /**
     * Symbol rows + totals. When missing history will be downloaded first, excluded symbols (no or too little
     * history) stay PENDING so the download step sees them; they are re-checked after it.
     */
    private void populateSymbols(long jobId, UniverseResolver.Resolution res, boolean downloadFirst, Instant now) {
        for (Map.Entry<String, String> ex : res.exclusions().entrySet()) {
            jobs.insertSymbol(jobId, ex.getKey(), downloadFirst ? "PENDING" : "SKIPPED",
                    downloadFirst ? "awaiting download: " + ex.getValue() : ex.getValue(), now);
        }
        for (String sym : res.eligible()) {
            jobs.insertSymbol(jobId, sym, "PENDING", null, now);
        }
        jobs.setTotals(jobId, res.eligible().size() + res.exclusions().size(),
                downloadFirst ? 0 : res.exclusions().size(), now);
    }

    /** The ingest option downloads missing history only where a live ingestor exists (never in DEMO mode). */
    private boolean downloadsFirst(JobRequest req) {
        return Boolean.TRUE.equals(req.ingest()) && ingestion != null;
    }

    /** Request with the default dev/OOS cutoff (or backtest held-out boundary) filled in; same instance if set. */
    private static JobRequest withDefaultCutoff(Kind kind, JobRequest req, UniverseResolver.Coverage coverage) {
        if (kind != Kind.BACKTEST && req.devCutoff() == null) {
            return req.withDevCutoff(DevOosSplit.defaultCutoff(req.from(), req.to(), coverage));
        }
        if (kind == Kind.BACKTEST && req.oosFrom() == null) {
            return req.withOosFrom(DevOosSplit.defaultCutoff(req.from(), req.to(), coverage));
        }
        return req;
    }

    /** Re-queue an INTERRUPTED or FAILED job: FAILED symbols retry, DONE contributions persist. */
    public JobView resume(long id) {
        ValidationJobStore.Job j = jobs.job(id);
        if (j == null) {
            throw new IllegalArgumentException("Unknown job " + id);
        }
        if (!List.of("INTERRUPTED", "FAILED", "QUEUED").contains(j.status())) {
            throw new IllegalStateException("Job " + id + " is " + j.status() + " — only "
                    + "INTERRUPTED/FAILED/QUEUED jobs can resume");
        }
        try {
            JobRequest req = json.readValue(j.params(), JobRequest.class);
            Kind kind = Kind.valueOf(j.kind());
            Instant now = Instant.now(clock);
            int retried = jobs.resetFailed(id, now);
            jobs.decrementFailed(id, retried);
            int minBars = minBarsFor(kind);
            var res = resolver.resolve(req.universe(), req.symbols(), minBars,
                    req.from(), req.to());
            if (!jobs.hasSymbolRows(id)) {
                // submit-time orphan: job row exists but symbols were never populated
                populateSymbols(id, res, downloadsFirst(req), now);
            }
            jobs.requeue(id); // atomic INTERRUPTED/FAILED→QUEUED; cannot clobber RUNNING
            var coverage = res.coverage();
            pool.submit(() -> runJob(id, kind, req, coverage));
            return view(id);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Could not parse job params for resume", e);
        }
    }

    public List<JobView> list() {
        return jobs.jobs().stream().map(this::toView).toList();
    }

    public JobView view(long id) {
        ValidationJobStore.Job j = jobs.job(id);
        if (j == null) {
            throw new IllegalArgumentException("Unknown job " + id);
        }
        return toView(j);
    }

    /** Stored result JSON (null while running). */
    public String resultJson(long id) {
        ValidationJobStore.Job j = jobs.job(id);
        return j == null ? null : j.result();
    }

    private JobView toView(ValidationJobStore.Job j) {
        return new JobView(j.id(), j.kind(), j.universe(), j.status(), j.totalSymbols(),
                j.doneSymbols(), j.failedSymbols(), j.skippedSymbols(), j.createdAt(),
                j.startedAt(), j.finishedAt(), jobs.statusCounts(j.id()), j.error());
    }

    // ── job execution ─────────────────────────────────────────────────────────

    private void runJob(long id, Kind kind, JobRequest req, UniverseResolver.Coverage coverage) {
        // Atomic claim — if another dispatcher (startup recovery, resume, or a duplicate
        // submit) already claimed this job, this invocation is a no-op.
        if (!jobs.claim(id, Instant.now(clock))) {
            return;
        }
        Instant now = Instant.now(clock);
        try {
            if (!jobs.hasSymbolRows(id)) {
                int minBars = minBarsFor(kind);
                var res = resolver.resolve(req.universe(), req.symbols(), minBars,
                        req.from(), req.to());
                populateSymbols(id, res, downloadsFirst(req), now);
            }
            JobRequest run = req;
            UniverseResolver.Coverage cov = coverage;
            if (downloadsFirst(req)) {
                Map<String, String> failures = ingestPhase(id, kind, jobs.symbolsByStatus(id, "PENDING"));
                var res = recheckAfterDownload(id, kind, req, failures);
                cov = res.coverage();
                run = withDefaultCutoff(kind, req, cov);
                if (run != req) {
                    jobs.updateParams(id, serialize(run)); // saved before scanning: a resume reuses it
                }
            }
            switch (kind) {
                case PATTERNS -> runPatterns(id, run, cov);
                case BIAS -> runBias(id, run, cov);
                case BACKTEST -> runBacktest(id, run, cov);
            }
        } catch (Exception e) {
            jobs.finish(id, "FAILED", null, e.getMessage(), Instant.now(clock));
        }
    }

    /**
     * Downloads history for PENDING symbols that have less than this kind's minimum; reuses the checkpointed
     * ingestor. Returns symbol → error for downloads that failed (not fatal: the re-check reports them).
     */
    private Map<String, String> ingestPhase(long id, Kind kind, List<String> pending) {
        Map<String, String> failures = new java.util.HashMap<>();
        int minBars = minBarsFor(kind);
        for (String sym : pending) {
            try {
                if (store.count(sym) < minBars) {
                    var r = ingestion.ingest(sym);
                    if (r.error() != null) {
                        failures.put(sym, r.error());
                    }
                }
            } catch (RuntimeException e) {
                failures.put(sym, e.getMessage());
            }
        }
        return failures;
    }

    /**
     * After the download: symbols still short (or without data) become SKIPPED with the reason, and coverage and
     * totals are recomputed from what is stored now. Symbols already DONE/FAILED/SKIPPED are left as they are.
     */
    private UniverseResolver.Resolution recheckAfterDownload(long id, Kind kind, JobRequest req,
                                                             Map<String, String> failures) {
        var res = resolver.resolve(req.universe(), req.symbols(), minBarsFor(kind), req.from(), req.to());
        Instant now = Instant.now(clock);
        List<String> pending = jobs.symbolsByStatus(id, "PENDING");
        for (Map.Entry<String, String> ex : res.exclusions().entrySet()) {
            if (pending.contains(ex.getKey())) {
                String failed = failures.get(ex.getKey());
                jobs.markSymbol(id, ex.getKey(), "SKIPPED",
                        failed == null ? ex.getValue() : ex.getValue() + "; download failed: " + failed, null, now);
            }
        }
        int skipped = jobs.symbolsByStatus(id, "SKIPPED").size();
        jobs.setTotals(id, res.eligible().size() + res.exclusions().size(), skipped, now);
        return res;
    }

    private void runPatterns(long id, JobRequest req, UniverseResolver.Coverage coverage) {
        LocalDate from = req.from() == null ? LocalDate.of(1900, 1, 1) : req.from();
        LocalDate to = req.to() == null ? LocalDate.now(clock) : req.to();
        List<PriceBar> bench = req.benchmark() == null || req.benchmark().isBlank()
                ? List.of() : store.load(req.benchmark(), LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        RegimeHistory regimes = regimeHistory();

        for (String sym : jobs.symbolsByStatus(id, "PENDING")) {
            try {
                jobs.deleteSymbolRows(id, sym); // retry-safe: clear partial prior writes
                var outcome = patterns.scanSymbol(sym, from, to, regimes, bench, 5);
                jobs.insertEvents(id, outcome.events());
                jobs.markSymbol(id, sym, "DONE", outcome.bars() + " bars, "
                        + outcome.events().size() + " events", null, Instant.now(clock));
            } catch (RuntimeException e) {
                jobs.markSymbol(id, sym, "FAILED", e.getMessage(), null, Instant.now(clock));
            }
        }
        aggregatePatterns(id, req, coverage, from, to);
    }

    private void aggregatePatterns(long id, JobRequest req, UniverseResolver.Coverage coverage,
                                   LocalDate from, LocalDate to) {
        LocalDate devCutoff = req.devCutoff() != null ? req.devCutoff()
                : DevOosSplit.defaultCutoff(from, to, coverage);
        PatternStudyService.Aggregator agg = new PatternStudyService.Aggregator(devCutoff);
        jobs.streamEvents(id, agg::accept);
        var report = agg.build(doneCount(id), jobs.eventSymbolCount(id), coverage, from, to,
                failedMap(id));
        finish(id, report);
    }

    private void runBias(long id, JobRequest req, UniverseResolver.Coverage coverage) {
        LocalDate from = req.from() == null ? LocalDate.of(1900, 1, 1) : req.from();
        LocalDate to = req.to() == null ? LocalDate.now(clock) : req.to();
        var bench = bias.benchmarkSeries(req.benchmark());
        RegimeHistory regimes = regimeHistory();
        // legacy jobs (params saved before cutoffs were resolved at submit) fall back here
        LocalDate oosFrom = req.devCutoff() != null ? req.devCutoff()
                : DevOosSplit.defaultCutoff(from, to, coverage);

        for (String sym : jobs.symbolsByStatus(id, "PENDING")) {
            try {
                jobs.deleteSymbolRows(id, sym); // retry-safe: clear partial prior writes
                var outcome = bias.scoreSymbol(sym, from, to, regimes, bench, oosFrom);
                jobs.insertSamples(id, outcome.samples());
                jobs.markSymbol(id, sym, "DONE", outcome.bars() + " bars, "
                        + outcome.samples().size() + " samples", null, Instant.now(clock));
            } catch (RuntimeException e) {
                jobs.markSymbol(id, sym, "FAILED", e.getMessage(), null, Instant.now(clock));
            }
        }
        BiasValidationService.Aggregator agg = new BiasValidationService.Aggregator();
        jobs.streamSamples(id, agg::accept);
        var report = agg.build(doneCount(id), from, to,
                req.benchmark(), coverage, failedMap(id));
        finish(id, report);
    }

    private void runBacktest(long id, JobRequest req, UniverseResolver.Coverage coverage) {
        String strategy = req.strategy() == null ? "momentum_breakout" : req.strategy();
        double cost = req.costBps() == null ? BacktestService.DEFAULT_COST_BPS : req.costBps();
        double slip = req.slippageBps() == null ? 0 : req.slippageBps();
        BacktestEngine.Sizing sizing = req.sizing() == null ? BacktestEngine.Sizing.ALL_IN
                : BacktestEngine.Sizing.valueOf(req.sizing());
        double risk = req.riskPct() == null ? 0 : req.riskPct();

        for (String sym : jobs.symbolsByStatus(id, "PENDING")) {
            try {
                var rep = backtests.run(List.of(sym), strategy, req.from(), req.to(),
                        cost, slip, sizing, risk, null);
                if (rep.results().isEmpty()) {
                    jobs.markSymbol(id, sym, "SKIPPED",
                            rep.skipped().isEmpty() ? "insufficient history"
                                    : rep.skipped().get(0).reason(), null, Instant.now(clock));
                } else {
                    jobs.markSymbol(id, sym, "DONE", null,
                            json.writeValueAsString(rep.results().get(0)), Instant.now(clock));
                }
            } catch (Exception e) {
                jobs.markSymbol(id, sym, "FAILED", e.getMessage(), null, Instant.now(clock));
            }
        }
        aggregateBacktest(id, req, coverage);
    }

    private void aggregateBacktest(long id, JobRequest req, UniverseResolver.Coverage coverage) {
        try {
            List<BacktestResult> results = new ArrayList<>();
            for (String payload : jobs.payloads(id)) {
                results.add(json.readValue(payload, BacktestResult.class));
            }
            var agg = BacktestService.aggregate(results);
            String strategy = req.strategy() == null ? "momentum_breakout" : req.strategy();
            var split = backtests.split(results, strategy, req.oosFrom(),
                    req.sizing() == null || BacktestEngine.Sizing.ALL_IN.name().equals(req.sizing()));
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("strategy", req.strategy());
            report.put("coverage", coverage);
            report.put("aggregate", agg);
            report.put("oosFrom", req.oosFrom());
            report.put("inSample", split.inSample());
            report.put("outOfSample", split.outOfSample());
            report.put("purgedTrades", split.purgedTrades());
            report.put("oosCi95LoPct", split.oosCi95LoPct());
            report.put("oosCi95HiPct", split.oosCi95HiPct());
            report.put("oosEvidence", split.oosEvidence());
            report.put("windows", split.windows());
            report.put("windowSummary", split.windowSummary());
            report.put("symbolsWithResults", results.size());
            report.put("failedSymbols", failedMap(id));
            report.put("skippedSymbols", skippedMap(id));
            report.put("notes", List.of(
                    "Per-symbol independent runs; no portfolio-level capital constraints",
                    "Payloads are per-symbol BacktestResult JSON — aggregated post-hoc",
                    "In-sample trades still open at the held-out cutoff are purged",
                    "Held-out label compares the average trade return with 0% (cash), not buy-hold",
                    "Walk-forward windows evaluate fixed rules across time; nothing is fitted per window"));
            finish(id, report);
        } catch (Exception e) {
            jobs.finish(id, "FAILED", null, "backtest aggregation failed: " + e.getMessage(),
                    Instant.now(clock));
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private RegimeHistory regimeHistory() {
        Map<String, List<PriceBar>> bench = new LinkedHashMap<>();
        for (String b : benchmarks) {
            List<PriceBar> bars = store.load(b, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
            if (!bars.isEmpty()) {
                bench.put(b, bars);
            }
        }
        return bench.isEmpty() ? null : new RegimeHistory(bench, regimeAnalyzer);
    }

    /** DONE symbols at aggregation time — correct across resumes (done rows persist). */
    private int doneCount(long id) {
        return jobs.statusCounts(id).getOrDefault("DONE", 0);
    }

    private Map<String, String> failedMap(long id) {
        Map<String, String> m = new LinkedHashMap<>();
        jobs.failedSymbols(id).forEach(s -> m.put(s[0], s[1]));
        return m;
    }

    private Map<String, String> skippedMap(long id) {
        Map<String, String> m = new LinkedHashMap<>();
        jobs.skippedSymbols(id).forEach(s -> m.put(s[0], s[1]));
        return m;
    }

    private void finish(long id, Object report) {
        try {
            jobs.finish(id, "COMPLETE", json.writeValueAsString(report), null, Instant.now(clock));
        } catch (Exception e) {
            jobs.finish(id, "FAILED", null, "result serialization failed: " + e.getMessage(),
                    Instant.now(clock));
        }
    }
}
