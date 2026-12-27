package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestService;
import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBiasService;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceHistoryIngestionService;
import com.lhakpa.stock_analyzer11102026.provider.MarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore;
import com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The validation "ingest" option in LIVE mode: symbols with missing or short history must reach the download
 * step, be re-checked afterwards, and the default cutoff must come from the downloaded data and be saved.
 */
class ValidationJobIngestTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2024-06-03T22:00:00Z"), ZoneOffset.UTC);

    JdbcTemplate jdbc;
    PriceBarStore bars;
    ValidationJobStore jobs;
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    /** symbol → how many bars the fake provider serves; absent = provider failure. */
    final Map<String, Integer> provided = new ConcurrentHashMap<>();
    final Map<String, AtomicInteger> downloads = new ConcurrentHashMap<>();
    DriverManagerDataSource ds;

    @BeforeEach
    void setUp() {
        ds = new DriverManagerDataSource("jdbc:h2:mem:vjingest-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = new JdbcTemplate(ds);
        bars = new PriceBarStore(jdbc);
        jobs = new ValidationJobStore(jdbc);
    }

    static List<PriceBar> series(LocalDate start, int n) {
        List<PriceBar> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double h = 101 + 0.02 * (i % 5);
            double l = 99.5 - 0.03 * (i % 4);
            out.add(new PriceBar(start.plusDays(i), 100, h, l, 100.3, 1_000_000));
        }
        return out;
    }

    MarketDataProvider provider() {
        return new MarketDataProvider() {
            @Override
            public PriceSeries dailyBars(String symbol, LocalDate from, LocalDate to) {
                downloads.computeIfAbsent(symbol, k -> new AtomicInteger()).incrementAndGet();
                Integer n = provided.get(symbol);
                if (n == null) {
                    throw new ProviderUnavailableException("feed down for " + symbol);
                }
                return new PriceSeries(symbol, Timeframe.DAILY, series(LocalDate.of(2023, 1, 2), n), null);
            }

            @Override
            public String name() {
                return "fake";
            }
        };
    }

    ValidationJobService service(boolean live) {
        ScoringProperties props = new ScoringProperties();
        PriceHistoryIngestionService ingestor = live ? new PriceHistoryIngestionService(provider(), bars,
                new TransactionTemplate(new DataSourceTransactionManager(ds)), CLOCK, 2, 5, "iex") : null;
        return new ValidationJobService(jobs, new UniverseResolver(new UniverseCatalog(new SymbolMasterStore(jdbc)), bars),
                new PatternStudyService(bars),
                new BiasValidationService(bars, new TechnicalAnalyzer(props), new DirectionalBiasService()),
                new BacktestService(bars, List.of(), props), bars, new MarketRegimeAnalyzer(props), List.of("SPY"),
                ingestor, json, CLOCK, 1);
    }

    static ValidationJobService.JobRequest patterns(List<String> symbols, boolean ingest) {
        return new ValidationJobService.JobRequest(UniverseResolver.CUSTOM, symbols, null, null, null, null,
                null, null, null, null, null, null, ingest);
    }

    ValidationJobService.JobView await(ValidationJobService service, long id) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            var v = service.view(id);
            if (List.of("COMPLETE", "FAILED").contains(v.status())) {
                return v;
            }
            Thread.sleep(100);
        }
        fail("job " + id + " did not finish");
        return null;
    }

    String detail(long jobId, String symbol) {
        return jdbc.queryForObject("SELECT detail FROM validation_job_symbol WHERE job_id = ? AND symbol = ?",
                String.class, jobId, symbol);
    }

    @Test
    void symbolWithNoHistoryIsDownloadedAndCompletesWithACutoffFromTheDownloadedData() throws Exception {
        provided.put("AAA", 200);
        var service = service(true);

        var done = await(service, service.submit(ValidationJobService.Kind.PATTERNS, patterns(List.of("AAA"), true)).id());

        assertEquals("COMPLETE", done.status());
        assertEquals(1, done.totalSymbols());
        assertEquals(1, done.doneSymbols());
        assertEquals(0, done.skippedSymbols());
        assertEquals(200, bars.count("AAA"));
        // 70% of 2023-01-02 .. 2023-07-20 (the downloaded span), saved before scanning
        String params = jobs.job(done.id()).params();
        assertTrue(params.contains("\"devCutoff\":\"2023-05-21\""), params);
        assertTrue(service.resultJson(done.id()).contains("\"devCutoff\":\"2023-05-21\""));
    }

    @Test
    void symbolStillTooShortAfterDownloadIsSkippedWithTheReason() throws Exception {
        provided.put("SHORT", 50);
        var service = service(true);

        var done = await(service, service.submit(ValidationJobService.Kind.PATTERNS, patterns(List.of("SHORT"), true)).id());

        assertEquals("COMPLETE", done.status());
        assertEquals(1, done.totalSymbols());
        assertEquals(1, done.skippedSymbols());
        assertEquals(1, downloads.get("SHORT").get());
        assertTrue(detail(done.id(), "SHORT").contains("insufficient history: 50 bars < 124"), detail(done.id(), "SHORT"));
    }

    @Test
    void symbolWhoseDownloadFailsIsSkippedAndTheOthersStillRun() throws Exception {
        provided.put("AAA", 200);                // "BROKEN" is absent: its download fails
        var service = service(true);

        var done = await(service, service.submit(ValidationJobService.Kind.PATTERNS,
                patterns(List.of("AAA", "BROKEN"), true)).id());

        assertEquals("COMPLETE", done.status());
        assertEquals(2, done.totalSymbols());
        assertEquals(1, done.doneSymbols());
        assertEquals(1, done.skippedSymbols());
        String why = detail(done.id(), "BROKEN");
        assertTrue(why.contains("no stored bars") && why.contains("download failed") && why.contains("feed down"), why);
    }

    @Test
    void resumedJobKeepsTheSavedCutoffEvenWhenDataGrewMeanwhile() throws Exception {
        provided.put("AAA", 200);
        var service = service(true);
        var first = await(service, service.submit(ValidationJobService.Kind.PATTERNS, patterns(List.of("AAA"), true)).id());
        String saved = jobs.job(first.id()).params();

        // crash mid-job, then more history arrives before the resume
        jobs.setStatus(first.id(), "INTERRUPTED", Instant.now(), false, true);
        jobs.markSymbol(first.id(), "AAA", "FAILED", "simulated crash", null, Instant.now());
        bars.insert("AAA", series(LocalDate.of(2023, 7, 21), 150), "test", "iex", Instant.EPOCH);

        var done = await(service, service.resume(first.id()).id());

        assertEquals("COMPLETE", done.status());
        assertEquals(1, done.doneSymbols());
        assertEquals(saved, jobs.job(first.id()).params());
        assertTrue(service.resultJson(done.id()).contains("\"devCutoff\":\"2023-05-21\""));
    }

    @Test
    void duplicateSubmitAfterTheDownloadReusesTheJob() throws Exception {
        provided.put("AAA", 200);
        var service = service(true);
        var first = await(service, service.submit(ValidationJobService.Kind.PATTERNS, patterns(List.of("AAA"), true)).id());
        jobs.setStatus(first.id(), "INTERRUPTED", Instant.now(), false, true);

        var again = service.submit(ValidationJobService.Kind.PATTERNS, patterns(List.of("AAA"), true));

        assertEquals(first.id(), again.id(), "an identical request must reuse the equivalent job");
        assertEquals("COMPLETE", await(service, again.id()).status());
    }

    @Test
    void minimumHistoryIsTheJobsOwnKind() throws Exception {
        bars.insert("TEN", series(LocalDate.of(2023, 1, 2), 10), "test", "iex", Instant.EPOCH);
        var service = service(true);
        var req = new ValidationJobService.JobRequest(UniverseResolver.CUSTOM, List.of("TEN"), null, null, null, null,
                "buyhold", null, null, null, null, null, true);

        await(service, service.submit(ValidationJobService.Kind.BACKTEST, req).id());

        assertNull(downloads.get("TEN"), "10 bars are enough for a backtest; nothing to download");
    }

    @Test
    void withIngestFalseNothingIsDownloadedAndBehaviorIsUnchanged() throws Exception {
        provided.put("AAA", 200);
        var service = service(true);

        var done = await(service, service.submit(ValidationJobService.Kind.PATTERNS, patterns(List.of("AAA"), false)).id());

        assertEquals("COMPLETE", done.status());
        assertEquals(1, done.skippedSymbols());
        assertEquals("no stored bars (never ingested)", detail(done.id(), "AAA"));
        assertNull(downloads.get("AAA"));
    }

    @Test
    void inDemoModeIngestTrueChangesNothing() throws Exception {
        var service = service(false);

        var done = await(service, service.submit(ValidationJobService.Kind.PATTERNS, patterns(List.of("AAA"), true)).id());

        assertEquals("COMPLETE", done.status());
        assertEquals(1, done.skippedSymbols());
        assertEquals("no stored bars (never ingested)", detail(done.id(), "AAA"));
    }
}
