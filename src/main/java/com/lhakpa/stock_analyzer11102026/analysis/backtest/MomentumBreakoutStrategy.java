package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.analysis.candle.MarketStructure;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.validation.RegimeHistory;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.util.List;

/**
 * Strategy A — momentum breakout via swing-structure resistance, not a fixed bar-count pivot.
 * Entry: close breaks a clustered resistance level on >=1.2x relative volume, close>SMA50 and
 * SMA50>SMA200 (trend alignment), market regime not UNFAVORABLE when regime data is available.
 * Stop: broken level minus 1.5 ATR(14). Exit: close below SMA50 or 63 sessions held.
 * Signals evaluate on the signal bar's close; the engine fills at the next open (no look-ahead).
 */
public class MomentumBreakoutStrategy implements BacktestStrategy {

    private static final int WARMUP = 201;
    private static final int EXIT_MA = 50;
    private static final int MAX_HOLD = 63;
    private static final int ATR = 14;
    private static final double MIN_RVOL = 1.2;

    private final RegimeHistory regimes; // nullable — regime gate skipped when absent

    public MomentumBreakoutStrategy(RegimeHistory regimes) {
        this.regimes = regimes;
    }

    @Override
    public String name() {
        return "momentum_breakout";
    }

    @Override
    public int warmupBars() {
        return WARMUP;
    }

    @Override
    public Decision onBar(List<PriceBar> h, Position pos) {
        int n = h.size();
        PriceBar last = h.get(n - 1);
        if (pos == null) {
            if (regimes != null && regimes.at(last.date()) == MarketRegime.UNFAVORABLE) {
                return Decision.hold();
            }
            double sma50 = sma(h, n, EXIT_MA);
            double sma200 = sma(h, n, 200);
            if (!(last.close() > sma50 && sma50 > sma200)) {
                return Decision.hold(); // trend alignment required
            }
            List<MarketStructure.Level> levels = MarketStructure.levels(h, 3, 0.015, 12);
            MarketStructure.Breakout bo = MarketStructure.breakout(h, levels, 0.3, MIN_RVOL);
            if (bo == null || !bo.broken() || bo.relVolume() < MIN_RVOL) {
                return Decision.hold();
            }
            double atr = atr(h);
            double stop = bo.level() - 1.5 * atr;
            return Decision.enter(stop, String.format(
                    "structure breakout above %.2f on %.2fx vol, SMA50>SMA200", bo.level(), bo.relVolume()));
        }
        int age = n - 1 - pos.entryIndex();
        if (age >= MAX_HOLD) {
            return Decision.exit("held " + age + " sessions (max " + MAX_HOLD + ")");
        }
        if (last.close() < sma(h, n, EXIT_MA)) {
            return Decision.exit("close below SMA" + EXIT_MA);
        }
        return Decision.hold();
    }

    private static double sma(List<PriceBar> h, int n, int window) {
        int from = Math.max(0, n - window);
        double s = 0;
        for (int i = from; i < n; i++) {
            s += h.get(i).close();
        }
        return s / (n - from);
    }

    private static double atr(List<PriceBar> h) {
        int n = h.size();
        double atr = 0;
        int cnt = 0;
        for (int i = Math.max(1, n - ATR); i < n; i++) {
            PriceBar b = h.get(i), p = h.get(i - 1);
            atr += Math.max(b.high() - b.low(),
                    Math.max(Math.abs(b.high() - p.close()), Math.abs(b.low() - p.close())));
            cnt++;
        }
        return cnt == 0 ? 0 : atr / cnt;
    }
}
