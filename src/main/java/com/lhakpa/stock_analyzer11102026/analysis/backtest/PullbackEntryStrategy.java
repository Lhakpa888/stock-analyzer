package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.analysis.candle.MarketStructure;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.validation.RegimeHistory;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.util.List;

/**
 * Strategy B — pullback entry in an established uptrend. Entry: structure is UPTREND,
 * {@link MarketStructure#pullback} reports price near SMA20/SMA50 or a support level WITH bullish
 * reversal evidence, market regime not UNFAVORABLE when available.
 * Stop (invalidation): pullback level minus 0.5 ATR(14) — a close through it negates the setup.
 * Exit: close below SMA50 or 63 sessions held. Signals on close, fills at next open.
 */
public class PullbackEntryStrategy implements BacktestStrategy {

    private static final int WARMUP = 201;
    private static final int EXIT_MA = 50;
    private static final int MAX_HOLD = 63;
    private static final int ATR = 14;

    private final RegimeHistory regimes;

    public PullbackEntryStrategy(RegimeHistory regimes) {
        this.regimes = regimes;
    }

    @Override
    public String name() {
        return "pullback_entry";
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
            MarketStructure.Structure st = MarketStructure.structure(h, 3);
            if (st.trend() != MarketStructure.Trend.UPTREND) {
                return Decision.hold();
            }
            List<MarketStructure.Level> levels = MarketStructure.levels(h, 3, 0.015, 12);
            MarketStructure.Pullback pb = MarketStructure.pullback(h, st.trend(),
                    sma(h, n, 20), sma(h, n, EXIT_MA), levels, 0.02);
            if (pb == null || !pb.present() || !pb.reversalEvidence()) {
                return Decision.hold();
            }
            double atr = atr(h);
            double stop = pb.nearLevel() - 0.5 * atr;
            return Decision.enter(stop, String.format(
                    "pullback to %s %.2f in uptrend with reversal evidence", pb.levelKind(), pb.nearLevel()));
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
