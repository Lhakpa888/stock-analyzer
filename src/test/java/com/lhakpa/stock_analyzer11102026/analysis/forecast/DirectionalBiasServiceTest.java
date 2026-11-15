package com.lhakpa.stock_analyzer11102026.analysis.forecast;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DirectionalBiasServiceTest {

    private final DirectionalBiasService svc = new DirectionalBiasService();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-15T00:00:00Z"), ZoneOffset.UTC);

    private static List<PriceBar> trendingBars(int n, double start, double slopePct) {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 1);
        double px = start;
        for (int i = 0; i < n; i++) {
            px *= (1 + slopePct / 100 + 0.012 * Math.sin(i * 1.7));  // trend + realistic daily noise
            long vol = 5_000_000 + i * 10_000L + (long) (1_000_000 * Math.abs(Math.sin(i * 2.3)));
            bars.add(new PriceBar(d.plusDays(i), px * 0.99, px * 1.01, px * 0.98, px, vol));
        }
        return bars;
    }

    private TechnicalSnapshot snapshot(List<PriceBar> bars) {
        PriceSeries s = new PriceSeries("X", Timeframe.DAILY, bars,
                new DataSourceInfo("test", null, null, false, null));
        return new TechnicalAnalyzer(new ScoringProperties())
                .analyze(s);
    }

    @Test
    void steadyUptrendScoresBullish() {
        List<PriceBar> bars = trendingBars(260, 100, 0.25);
        DirectionalBias b = svc.score(bars, snapshot(bars), MarketRegime.FAVORABLE, clock);
        assertTrue(b.score() >= 62, "score " + b.score() + " should be >=62: " + b.factors());
        assertEquals(DirectionalBias.Bias.BULLISH, b.bias());
        assertNotNull(b.expectedRange());
        assertTrue(b.expectedRange().low() < bars.get(bars.size() - 1).close());
        assertTrue(b.expectedRange().high() > bars.get(bars.size() - 1).close());
        assertFalse(b.reasons().isEmpty());
    }

    @Test
    void steadyDowntrendScoresBearish() {
        List<PriceBar> bars = trendingBars(260, 200, -0.25);
        DirectionalBias b = svc.score(bars, snapshot(bars), MarketRegime.UNFAVORABLE, clock);
        assertTrue(b.score() <= 38, "score " + b.score() + " should be <=38: " + b.factors());
        assertEquals(DirectionalBias.Bias.BEARISH, b.bias());
        assertFalse(b.risks().isEmpty());
    }

    @Test
    void unfavorableRegimeLowersScoreButDoesNotGate() {
        List<PriceBar> bars = trendingBars(260, 100, 0.25);
        TechnicalSnapshot snap = snapshot(bars);
        int fav = svc.score(bars, snap, MarketRegime.FAVORABLE, clock).score();
        int unfav = svc.score(bars, snap, MarketRegime.UNFAVORABLE, clock).score();
        assertEquals(8, fav - unfav, "regime is a 10-pt factor: FAVORABLE(10) - UNFAVORABLE(2) = 8");
    }

    @Test
    void insufficientBarsReturnNeutralWithReason() {
        List<PriceBar> bars = trendingBars(30, 100, 0.1);
        DirectionalBias b = svc.score(bars, null, MarketRegime.UNKNOWN, clock);
        assertEquals(DirectionalBias.Bias.NEUTRAL, b.bias());
        assertEquals(50, b.score());
        assertNull(b.expectedRange());
        assertTrue(b.reasons().get(0).contains("history"));
    }
}
