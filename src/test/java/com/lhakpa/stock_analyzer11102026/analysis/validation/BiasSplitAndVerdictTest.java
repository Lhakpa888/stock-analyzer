package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBiasService;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bias validation integrity: one calendar dev/OOS cutoff across all symbols, dev forward
 * windows purged where they reach into OOS, and a verdict that requires the top bucket's
 * excess confidence interval to clear zero.
 */
class BiasSplitAndVerdictTest {

    private static final LocalDate CUTOFF = LocalDate.of(2024, 12, 1);

    PriceBarStore store;
    BiasValidationService svc;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:bsv-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        store = new PriceBarStore(new JdbcTemplate(ds));
        svc = new BiasValidationService(store, new TechnicalAnalyzer(new ScoringProperties()),
                new DirectionalBiasService());
    }

    private static List<PriceBar> series(LocalDate start, int n) {
        List<PriceBar> bars = new ArrayList<>();
        double px = 50;
        for (int i = 0; i < n; i++) {
            px *= 1 + 0.0012 + 0.008 * Math.sin(i * 1.3);
            bars.add(new PriceBar(start.plusDays(i), px * 0.995, px * 1.005, px * 0.99, px, 4_000_000));
        }
        return bars;
    }

    @Test
    @DisplayName("dev/OOS is one calendar cutoff for every symbol, regardless of history length")
    void oosFlagFollowsGlobalCutoff() {
        store.insert("LONG", series(LocalDate.of(2024, 1, 1), 420), "test", "iex", Instant.EPOCH);
        store.insert("SHORT", series(LocalDate.of(2024, 4, 1), 330), "test", "iex", Instant.EPOCH);
        for (String sym : List.of("LONG", "SHORT")) {
            var out = svc.scoreSymbol(sym, LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1),
                    null, new TreeMap<>(), CUTOFF);
            assertFalse(out.samples().isEmpty(), sym);
            for (ValidationSample s : out.samples()) {
                assertEquals(!s.date().isBefore(CUTOFF), s.oos(), sym + " sample " + s.date());
            }
        }
    }

    @Test
    @DisplayName("dev samples drop horizons whose forward window ends on/after the cutoff")
    void devForwardWindowsArePurgedAtCutoff() {
        List<PriceBar> bars = series(LocalDate.of(2024, 1, 1), 420);
        store.insert("LONG", bars, "test", "iex", Instant.EPOCH);
        Map<LocalDate, Integer> idx = new TreeMap<>();
        for (int i = 0; i < bars.size(); i++) {
            idx.put(bars.get(i).date(), i);
        }
        var out = svc.scoreSymbol("LONG", LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1),
                null, new TreeMap<>(), CUTOFF);
        int[] h = {5, 21, 63};
        int purged = 0;
        for (ValidationSample s : out.samples()) {
            if (s.oos()) {
                continue;
            }
            int t = idx.get(s.date());
            for (int k = 0; k < h.length; k++) {
                boolean crosses = !bars.get(t + h[k]).date().isBefore(CUTOFF);
                if (crosses) {
                    purged++;
                    assertEquals(null, s.fwd()[k], "dev " + s.date() + " h=" + h[k] + " leaks into OOS");
                } else {
                    assertTrue(s.fwd()[k] != null, "dev " + s.date() + " h=" + h[k] + " wrongly purged");
                }
            }
        }
        assertTrue(purged > 0, "fixture should include dev windows that cross the cutoff");
    }

    // ── verdict ───────────────────────────────────────────────────────────────

    /** 10 symbols × 10 OOS samples per bucket; hi bucket per-symbol 21d return from {@code hiMean}. */
    private static BiasValidationService.BiasReport verdictFixture(java.util.function.IntToDoubleFunction hiMean) {
        var agg = new BiasValidationService.Aggregator();
        Random rng = new Random(9);
        int seq = 0;
        for (int s = 0; s < 10; s++) {
            for (int i = 0; i < 10; i++) {
                LocalDate d = CUTOFF.plusDays(i * 7L);
                double lo = -1.0 + rng.nextGaussian() * 0.1;
                double hi = hiMean.applyAsDouble(s) + rng.nextGaussian() * 0.1;
                agg.accept(sample("S" + s, d, seq++, 10, lo));
                agg.accept(sample("S" + s, d, seq++, 90, hi));
            }
        }
        return agg.build(10, null, null, "SPY", null, Map.of());
    }

    private static ValidationSample sample(String sym, LocalDate d, int seq, int score, double fwd21) {
        return new ValidationSample(sym, d, seq, score, true, Map.of(),
                new Double[]{fwd21 / 3, fwd21, fwd21 * 2}, new Double[]{-1.0, -1.0, -1.0},
                new Double[]{0.0, 0.0, 0.0});
    }

    @Test
    @DisplayName("positive mean excess whose cluster CI straddles zero is not LIMITED EVIDENCE")
    void verdictRequiresExcessCiAboveZero() {
        // 6 symbols +3%, 4 symbols -1.5% → mean +1.2% but the symbol-level CI includes zero
        var rep = verdictFixture(s -> s < 6 ? 3.0 : -1.5);
        var top = rep.buckets().get(4).oos().get("21");
        assertTrue(top.excessPct() > 0 && top.ci95LoPct() <= 0,
                "fixture: positive excess, CI straddling zero — got " + top);
        assertFalse(rep.verdict().startsWith("LIMITED EVIDENCE"), rep.verdict());
    }

    @Test
    @DisplayName("consistent top-bucket excess with CI above zero still earns LIMITED EVIDENCE")
    void verdictLimitedWhenCiClearsZero() {
        var rep = verdictFixture(s -> 3.0);
        assertTrue(rep.verdict().startsWith("LIMITED EVIDENCE"), rep.verdict());
    }
}
