package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StrategyValidationTest {

    private final BacktestEngine engine = new BacktestEngine();

    private static List<PriceBar> flatThenBreakout(int flat, int rally) {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2024, 1, 1);
        double px = 100;
        for (int i = 0; i < flat; i++) {
            // gentle uptrend so SMA50>SMA200 forms
            px = 100 + 0.05 * i + 0.5 * Math.sin(i * 0.7);
            bars.add(new PriceBar(d.plusDays(i), px - 0.3, px + 0.8, px - 0.8, px, 1_000_000));
        }
        for (int i = 0; i < rally; i++) {
            px += 2.0;
            bars.add(new PriceBar(d.plusDays(flat + i), px - 0.5, px + 0.5, px - 1.0, px, 3_000_000));
        }
        return bars;
    }

    @Test
    void momentumBreakoutIsRegisteredAndTrades() {
        List<PriceBar> bars = flatThenBreakout(230, 40);
        BacktestResult r = engine.run("X", bars, new MomentumBreakoutStrategy(null));
        assertEquals("momentum_breakout", r.strategy());
        assertNotNull(r.winRatePct());
        assertFalse(r.trades().isEmpty(), "structure breakout should produce at least one trade");
        assertNotNull(r.buyHoldReturnPct());
    }

    @Test
    void pullbackStrategyIsRegistered() {
        List<PriceBar> bars = flatThenBreakout(260, 20);
        BacktestResult r = engine.run("X", bars, new PullbackEntryStrategy(null));
        assertEquals("pullback_entry", r.strategy());
        assertNotNull(r.buyHoldReturnPct());
    }

    @Test
    void costsReduceTotalReturnVersusZeroCost() {
        List<PriceBar> bars = flatThenBreakout(230, 40);
        var strat = new MomentumBreakoutStrategy(null);
        BacktestResult free = engine.run("X", bars, strat, 0);
        BacktestResult costly = engine.run("X", bars, strat, 10);
        if (free.trades().isEmpty()) {
            return; // no trades — nothing to compare
        }
        assertTrue(costly.totalReturnPct() <= free.totalReturnPct(),
                "10bps/side must not exceed zero-cost return");
        assertEquals(10.0, costly.costBps());
    }

    @Test
    void sharpeAndCagrAreReported() {
        List<PriceBar> bars = flatThenBreakout(230, 40);
        BacktestResult r = engine.run("X", bars, new MomentumBreakoutStrategy(null));
        // 60+ bar equity curve — metrics should be computable
        assertNotNull(r.cagrPct());
        assertNotNull(r.sharpeRatio());
    }
}
