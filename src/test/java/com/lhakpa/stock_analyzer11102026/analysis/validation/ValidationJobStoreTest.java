package com.lhakpa.stock_analyzer11102026.analysis.validation;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ValidationJobStoreTest {

    JdbcTemplate jdbc;
    ValidationJobStore store;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:vjs-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = new JdbcTemplate(ds);
        store = new ValidationJobStore(jdbc);
    }

    @Test
    void jobLifecycleAndProgress() {
        long id = store.createJob("PATTERNS", "STORED", "AAA,BBB", "{}", Instant.now());
        assertTrue(id > 0);
        store.insertSymbol(id, "AAA", "PENDING", null, Instant.now());
        store.insertSymbol(id, "BBB", "PENDING", null, Instant.now());
        store.insertSymbol(id, "CCC", "SKIPPED", "no stored bars", Instant.now());
        store.setTotals(id, 3, 1, Instant.now());
        store.markSymbol(id, "AAA", "DONE", "180 bars", null, Instant.now());
        store.markSymbol(id, "BBB", "FAILED", "boom", null, Instant.now());

        Map<String, Integer> counts = store.statusCounts(id);
        assertEquals(1, counts.get("DONE"));
        assertEquals(1, counts.get("FAILED"));
        assertEquals(1, counts.get("SKIPPED"));
        assertEquals(List.of("BBB"), store.symbolsByStatus(id, "FAILED"));

        var job = store.job(id);
        assertEquals(3, job.totalSymbols());
        assertEquals(1, job.doneSymbols());
        assertEquals(1, job.failedSymbols());
        assertEquals(1, job.skippedSymbols());
    }

    @Test
    void eventsRoundTrip() {
        long id = store.createJob("PATTERNS", "CUSTOM", "AAA", "{}", Instant.now());
        var e = new ValidationEvent("AAA", LocalDate.of(2024, 6, 3), "HAMMER", "BULLISH",
                "favorable|high|above", Map.of("vs_sma200", "above", "rel_volume", "high"),
                new Double[]{1.0, 2.0, 3.0, null}, new Double[]{-1.0, -2.0, -3.0, -4.0},
                new Double[]{0.5, 1.0, null, null});
        store.insertEvents(id, List.of(e));

        List<ValidationEvent> loaded = new ArrayList<>();
        store.streamEvents(id, loaded::add);
        assertEquals(1, loaded.size());
        var got = loaded.get(0);
        assertEquals("HAMMER", got.pattern());
        assertEquals("BULLISH", got.direction());
        assertEquals("favorable|high|above", got.matchKey());
        assertEquals("above", got.ctx().get("vs_sma200"));
        assertEquals(3.0, got.fwd()[2]);
        assertNull(got.fwd()[3]);
        assertNull(got.bench()[2]);
    }

    @Test
    void resumeFlipsFailedToPending() {
        long id = store.createJob("BIAS", "CUSTOM", "AAA", "{}", Instant.now());
        store.insertSymbol(id, "AAA", "FAILED", "err", Instant.now());
        int n = store.resetFailed(id, Instant.now());
        assertEquals(1, n);
        assertEquals(List.of("AAA"), store.symbolsByStatus(id, "PENDING"));
    }

    @Test
    void interruptStaleJobs() {
        long id = store.createJob("PATTERNS", "STORED", "", "{}", Instant.now());
        store.setStatus(id, "RUNNING", Instant.now(), true, false);
        int n = store.interruptStale(Instant.now());
        assertEquals(1, n);
        assertEquals("INTERRUPTED", store.job(id).status());
    }

    @Test
    void samplesRoundTrip() {
        long id = store.createJob("BIAS", "CUSTOM", "AAA", "{}", Instant.now());
        var s = new ValidationSample("AAA", LocalDate.of(2024, 6, 3), 7, 72, true,
                Map.of("Trend", new int[]{18, 25}),
                new Double[]{1.0, 2.0, null}, new Double[]{-1.0, -2.0, -3.0},
                new Double[]{0.5, null, null});
        store.insertSamples(id, List.of(s));
        List<ValidationSample> loaded = new ArrayList<>();
        store.streamSamples(id, loaded::add);
        assertEquals(1, loaded.size());
        var got = loaded.get(0);
        assertEquals(72, got.score());
        assertTrue(got.oos());
        assertArrayEquals(new int[]{18, 25}, got.factors().get("Trend"));
    }
}
