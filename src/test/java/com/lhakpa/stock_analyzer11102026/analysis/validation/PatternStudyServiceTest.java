package com.lhakpa.stock_analyzer11102026.analysis.validation;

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
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PatternStudyServiceTest {

    PriceBarStore store;
    PatternStudyService svc;

    private static List<PriceBar> flat(int n) {
        // all-bullish bars with varying ranges — no engulfing (same direction), minimal inside bars
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2024, 1, 1);
        for (int i = 0; i < n; i++) {
            double h = 100.4 + 0.02 * (i % 5);
            double l = 99.90 - 0.03 * (i % 4);
            bars.add(new PriceBar(d.plusDays(i), 100.0, h, l, 100.25, 1_000_000));
        }
        return bars;
    }

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:ps-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        store = new PriceBarStore(new JdbcTemplate(ds));
        svc = new PatternStudyService(store);
    }

    /** Uptrend with one planted bearish-then-bullish engulfing at index 100. */
    private List<PriceBar> seriesWithEngulfing() {
        List<PriceBar> bars = flat(180); // 63-bar max horizon: events at 100-107 need room
        // overwrite index 100-101: big bearish bar then bigger bullish bar engulfing it
        bars.set(100, new PriceBar(bars.get(100).date(), 102, 102.5, 98, 98.5, 2_000_000));
        bars.set(101, new PriceBar(bars.get(101).date(), 98, 105, 97.5, 104.5, 3_000_000));
        return bars;
    }

    @Test
    void countsEngulfingEventsAndMeasuresForwardReturns() {
        store.insert("AAA", seriesWithEngulfing(), "test", "iex", Instant.EPOCH);
        var rep = svc.study(List.of("AAA"), LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1), null);
        assertEquals(1, rep.symbolsScanned());
        var eng = rep.patterns().stream().filter(p -> p.pattern().equals("BULLISH_ENGULFING"))
                .findFirst().orElseThrow();
        assertTrue(eng.events() >= 1);
        ForwardStats w5 = eng.windows().get("5");
        assertNotNull(w5);
        assertEquals(eng.events(), w5.n());
        assertNotNull(w5.meanPct());
        assertNotNull(w5.medianPct());
        assertNotNull(w5.meanMaePct());
        assertTrue(rep.totalEvents() >= 1);
        assertFalse(rep.limitations().isEmpty());
    }

    @Test
    void suppressesOverlappingEventsWithinHorizon() {
        List<PriceBar> bars = seriesWithEngulfing();
        // plant a second engulfing 5 bars later — inside the 21-bar suppression window
        bars.set(106, new PriceBar(bars.get(106).date(), 102, 102.5, 98, 98.5, 2_000_000));
        bars.set(107, new PriceBar(bars.get(107).date(), 98, 105, 97.5, 104.5, 3_000_000));
        store.insert("AAA", bars, "test", "iex", Instant.EPOCH);
        var rep = svc.study(List.of("AAA"), LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1), null);
        var eng = rep.patterns().stream().filter(p -> p.pattern().equals("BULLISH_ENGULFING"))
                .findFirst().orElseThrow();
        assertEquals(1, eng.events(), "second event inside 21-bar window must be suppressed");
    }

    @Test
    void excludesEventsWithoutCompleteForwardWindow() {
        List<PriceBar> bars = seriesWithEngulfing();
        // plant engulfing at the very end — no 63-session forward window exists
        int n = bars.size();
        bars.set(n - 2, new PriceBar(bars.get(n - 2).date(), 102, 102.5, 98, 98.5, 2_000_000));
        bars.set(n - 1, new PriceBar(bars.get(n - 1).date(), 98, 105, 97.5, 104.5, 3_000_000));
        store.insert("AAA", bars, "test", "iex", Instant.EPOCH);
        var rep = svc.study(List.of("AAA"), LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1), null);
        var eng = rep.patterns().stream().filter(p -> p.pattern().equals("BULLISH_ENGULFING"))
                .findFirst().orElseThrow();
        assertEquals(1, eng.events(), "end-of-series event must not be counted");
    }

    @Test
    void baselineCoversNonEventBars() {
        store.insert("AAA", seriesWithEngulfing(), "test", "iex", Instant.EPOCH);
        var rep = svc.study(List.of("AAA"), LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1), null);
        ForwardStats base = rep.baselineWindows().get("21");
        assertNotNull(base);
        assertTrue(base.n() >= 5, "baseline is stride-sampled (every 5th non-event bar) — "
                + "expect ~10 obs for a 180-bar series, got " + base.n());
    }
}
