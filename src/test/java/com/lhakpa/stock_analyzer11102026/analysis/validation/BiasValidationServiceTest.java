package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBiasService;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BiasValidationServiceTest {

    PriceBarStore store;
    BiasValidationService svc;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:bv-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        store = new PriceBarStore(new JdbcTemplate(ds));
        ScoringProperties props = new ScoringProperties();
        svc = new BiasValidationService(store, new TechnicalAnalyzer(props), new DirectionalBiasService());
    }

    private static List<PriceBar> trending(int n, double start, double dailyPct) {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2024, 1, 1);
        double px = start;
        for (int i = 0; i < n; i++) {
            px *= (1 + dailyPct / 100 + 0.008 * Math.sin(i * 1.3));
            bars.add(new PriceBar(d.plusDays(i), px * 0.995, px * 1.005, px * 0.99, px, 4_000_000));
        }
        return bars;
    }

    @Test
    void reconstructsScoresIntoBuckets() {
        store.insert("UP", trending(340, 50, 0.15), "test", "iex", Instant.EPOCH);
        var rep = svc.validate(List.of("UP"), LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1), null, null);
        assertEquals(1, rep.symbolsScanned());
        assertTrue(rep.observations() > 0);
        assertEquals(5, rep.buckets().size());
        assertTrue(rep.buckets().stream().anyMatch(b -> b.observations() > 0));
        // uptrend should land in higher buckets
        int topObs = rep.buckets().stream().filter(b -> b.range().startsWith("6") || b.range().startsWith("8"))
                .mapToInt(BiasValidationService.BucketStats::observations).sum();
        assertTrue(topObs > 0, "steady uptrend should produce upper-bucket observations");
    }

    @Test
    void devAndOosSplitsArePopulated() {
        store.insert("UP", trending(340, 50, 0.15), "test", "iex", Instant.EPOCH);
        var rep = svc.validate(List.of("UP"), LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1), null, null);
        assertTrue(rep.oosObservations() > 0);
        assertNotNull(rep.oosBoundary());
        var anyBucket = rep.buckets().stream().filter(b -> b.observations() > 0).findFirst().orElseThrow();
        assertNotNull(anyBucket.dev().get("21"));
        assertNotNull(anyBucket.oos().get("21"));
    }

    @Test
    void insufficientDataProducesInsufficientVerdict() {
        store.insert("TINY", trending(270, 50, 0.1), "test", "iex", Instant.EPOCH);
        var rep = svc.validate(List.of("TINY"), LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1), null, null);
        assertTrue(rep.verdict().startsWith("INSUFFICIENT"), rep.verdict());
    }
}
