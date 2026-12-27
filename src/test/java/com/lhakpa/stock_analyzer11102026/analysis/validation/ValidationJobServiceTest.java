package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestService;
import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBiasService;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore;
import com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end job behavior on isolated H2: submit → scan → persist → aggregate → COMPLETE,
 * plus resume semantics. Polls the job status (async pool) with a bounded timeout.
 */
class ValidationJobServiceTest {

    JdbcTemplate jdbc;
    PriceBarStore bars;
    ValidationJobStore jobs;
    ValidationJobService service;
    ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:vjsvc-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = new JdbcTemplate(ds);
        bars = new PriceBarStore(jdbc);
        jobs = new ValidationJobStore(jdbc);
        ScoringProperties props = new ScoringProperties();
        var catalog = new UniverseCatalog(new SymbolMasterStore(jdbc));
        service = new ValidationJobService(jobs,
                new UniverseResolver(catalog, bars),
                new PatternStudyService(bars),
                new BiasValidationService(bars, new TechnicalAnalyzer(props), new DirectionalBiasService()),
                new BacktestService(bars, List.of(), props),
                bars, new MarketRegimeAnalyzer(props), List.of("SPY"),
                null, json, Clock.systemUTC(), 1);
    }

    private static List<PriceBar> series(int n) {
        List<PriceBar> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double h = 101 + 0.02 * (i % 5);
            double l = 99.5 - 0.03 * (i % 4);
            out.add(new PriceBar(LocalDate.of(2023, 1, 2).plusDays(i),
                    100, h, l, 100.3, 1_000_000));
        }
        return out;
    }

    private ValidationJobService.JobView await(long id, int seconds) throws Exception {
        long deadline = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            var v = service.view(id);
            if (List.of("COMPLETE", "FAILED").contains(v.status())) {
                return v;
            }
            Thread.sleep(100);
        }
        fail("job " + id + " did not finish within " + seconds + "s");
        return null;
    }

    @Test
    void patternsJobPersistsProgressAndResult() throws Exception {
        bars.insert("AAA", series(200), "test", "iex", Instant.EPOCH);
        bars.insert("SPY", series(200), "test", "iex", Instant.EPOCH);
        var req = new ValidationJobService.JobRequest(UniverseResolver.CUSTOM, List.of("AAA"),
                LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1), "SPY", null,
                null, null, null, null, null, null, false);
        var view = service.submit(ValidationJobService.Kind.PATTERNS, req);
        var done = await(view.id(), 30);
        assertEquals("COMPLETE", done.status());
        assertEquals(1, done.doneSymbols());
        String result = service.resultJson(done.id());
        assertNotNull(result);
        assertTrue(result.contains("\"patterns\""), "result JSON should contain the report");
        assertTrue(result.contains("\"baselineWindows\""));
        // no devCutoff requested → a default 70/30 cutoff is applied, never "no OOS at all"
        assertFalse(result.contains("\"devCutoff\":null"),
                "patterns job must default a dev/OOS cutoff when none is requested");
        // dates are ISO strings (not [y,m,d] arrays) in both the result and the saved params
        assertTrue(result.matches("(?s).*\"devCutoff\":\"\\d{4}-\\d{2}-\\d{2}\".*"),
                "result devCutoff must be an ISO date string");
        assertTrue(result.matches("(?s).*\"dataFrom\":\"\\d{4}-\\d{2}-\\d{2}\".*"),
                "coverage dates must be ISO date strings");
        assertTrue(jobs.job(done.id()).params().matches("(?s).*\"devCutoff\":\"\\d{4}-\\d{2}-\\d{2}\".*"),
                "params devCutoff must be an ISO date string");
        // …and it is persisted with the params so resumes/restarts reuse the same boundary
        assertFalse(jobs.job(done.id()).params().contains("\"devCutoff\":null"),
                "resolved cutoff must be saved in job params");
        // per-symbol progress row recorded event counts
        var counts = jobs.statusCounts(done.id());
        assertEquals(1, counts.get("DONE"));
    }

    @Test
    void insufficientHistorySymbolIsSkipped() throws Exception {
        bars.insert("SHORT", series(50), "test", "iex", Instant.EPOCH);
        var req = new ValidationJobService.JobRequest(UniverseResolver.CUSTOM, List.of("SHORT"),
                null, null, null, null, null, null, null, null, null, null, false);
        var view = service.submit(ValidationJobService.Kind.PATTERNS, req);
        var done = await(view.id(), 30);
        assertEquals("COMPLETE", done.status());
        assertEquals(1, done.skippedSymbols());
        assertTrue(service.resultJson(done.id()).contains("symbolsScanned\":0"));
    }

    @Test
    void resumeContinuesInterruptedJob() throws Exception {
        bars.insert("AAA", series(200), "test", "iex", Instant.EPOCH);
        var req = new ValidationJobService.JobRequest(UniverseResolver.CUSTOM, List.of("AAA"),
                null, null, null, null, null, null, null, null, null, null, false);
        var view = service.submit(ValidationJobService.Kind.PATTERNS, req);
        await(view.id(), 30);

        // simulate a crash mid-job: mark INTERRUPTED, push a symbol back to FAILED
        jobs.setStatus(view.id(), "INTERRUPTED", Instant.now(), false, true);
        jobs.markSymbol(view.id(), "AAA", "FAILED", "simulated crash", null, Instant.now());
        var resumed = service.resume(view.id());
        var done = await(resumed.id(), 30);
        assertEquals("COMPLETE", done.status());
        assertEquals(1, done.doneSymbols());
    }

    @Test
    void duplicateSubmissionReusesAndResumesEquivalentJob() throws Exception {
        bars.insert("AAA", series(200), "test", "iex", Instant.EPOCH);
        var req = new ValidationJobService.JobRequest(UniverseResolver.CUSTOM, List.of("AAA"),
                null, null, null, null, null, null, null, null, null, null, false);

        // Simulate a pre-fix orphan: job row exists (INTERRUPTED), symbols never populated
        String params = json.writeValueAsString(req);
        long orphanId = jobs.createJob("PATTERNS", "CUSTOM", "AAA", params, Instant.now());
        jobs.setStatus(orphanId, "INTERRUPTED", Instant.now(), false, true);

        // Same request → must reuse the orphan (not create job N+1) and process it
        var view = service.submit(ValidationJobService.Kind.PATTERNS, req);
        assertEquals(orphanId, view.id(), "duplicate submit should reuse the equivalent job");
        var done = await(view.id(), 30);
        assertEquals("COMPLETE", done.status());
        assertEquals(1, done.doneSymbols());
        assertEquals(0, jobs.symbolsByStatus(orphanId, "PENDING").size());
    }

    @Test
    void resumeOrphanPopulatesSymbolRows() throws Exception {
        bars.insert("AAA", series(200), "test", "iex", Instant.EPOCH);
        var req = new ValidationJobService.JobRequest(UniverseResolver.CUSTOM, List.of("AAA"),
                null, null, null, null, null, null, null, null, null, null, false);
        String params = json.writeValueAsString(req);
        long orphanId = jobs.createJob("PATTERNS", "CUSTOM", "AAA", params, Instant.now());
        assertFalse(jobs.hasSymbolRows(orphanId));

        var resumed = service.resume(orphanId);   // status QUEUED → requeued + dispatched
        var done = await(resumed.id(), 30);
        assertEquals("COMPLETE", done.status());
        assertEquals(1, done.doneSymbols());
        assertTrue(jobs.hasSymbolRows(orphanId));
        assertEquals(1, jobs.statusCounts(orphanId).get("DONE"));
    }

    @Test
    void claimIsAtomicSingleWinner() {
        long id = jobs.createJob("PATTERNS", "CUSTOM", "AAA", "{}", Instant.now());
        assertTrue(jobs.claim(id, Instant.now()), "first claim wins");
        assertFalse(jobs.claim(id, Instant.now()), "second claim loses — status is RUNNING");
        assertEquals("RUNNING", jobs.job(id).status());
    }

    @Test
    void interruptStaleOnlyTouchesRunning() {
        long running = jobs.createJob("BIAS", "CUSTOM", "AAA", "{}", Instant.now());
        jobs.setStatus(running, "RUNNING", Instant.now(), true, false);
        long queued = jobs.createJob("PATTERNS", "CUSTOM", "BBB", "{}", Instant.now());
        jobs.interruptStale(Instant.now());
        assertEquals("INTERRUPTED", jobs.job(running).status());
        assertEquals("QUEUED", jobs.job(queued).status(),
                "QUEUED jobs are undispatched work — recovered, not interrupted");
    }

    @Test
    void biasJobProducesCalibration() throws Exception {
        bars.insert("AAA", series(350), "test", "iex", Instant.EPOCH);
        bars.insert("SPY", series(350), "test", "iex", Instant.EPOCH);
        var req = new ValidationJobService.JobRequest(UniverseResolver.CUSTOM, List.of("AAA"),
                LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1), "SPY", null,
                null, null, null, null, null, null, false);
        var view = service.submit(ValidationJobService.Kind.BIAS, req);
        var done = await(view.id(), 30);
        assertEquals("COMPLETE", done.status());
        String result = service.resultJson(done.id());
        assertTrue(result.contains("\"calibration\""));
        assertTrue(result.contains("full_six_factor"));
    }

    @Test
    void backtestJobDefaultsAHeldOutPeriodAndReportsWalkForwardWindows() throws Exception {
        bars.insert("AAA", series(400), "test", "iex", Instant.EPOCH);
        var req = new ValidationJobService.JobRequest(UniverseResolver.CUSTOM, List.of("AAA"),
                null, null, null, null, "buyhold", null, null, null, null, null, false);
        var view = service.submit(ValidationJobService.Kind.BACKTEST, req);
        var done = await(view.id(), 30);
        assertEquals("COMPLETE", done.status());
        // no oosFrom requested → the shared 70/30 cutoff is resolved at submit and saved with the params
        assertTrue(jobs.job(done.id()).params().matches("(?s).*\"oosFrom\":\"\\d{4}-\\d{2}-\\d{2}\".*"),
                "backtest job must default and persist an out-of-sample cutoff");
        String result = service.resultJson(done.id());
        assertFalse(result.contains("\"outOfSample\":null"), "held-out row must be filled");
        assertTrue(result.contains("\"purgedTrades\""));
        assertTrue(result.contains("\"windows\""));
        assertTrue(result.contains("\"oosEvidence\""));
    }
}
