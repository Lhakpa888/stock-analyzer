package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.util.List;

/**
 * Mirrors the app's confirmed-breakout setup: close above the prior 50-bar high on relative volume >= the configured
 * breakout threshold, price above the 200-day average. Stop mirrors the evaluator: the tighter of
 * {@code stopAtrMultiple} x ATR(14) or {@code maxLossPct}% below the signal close. Exits on a close below SMA50 or
 * after 63 sessions (~3 months).
 */
public class BreakoutStrategy implements BacktestStrategy {

    private static final int PIVOT = 50;
    private static final int TREND = 200;
    private static final int EXIT_MA = 50;
    private static final int MAX_HOLD = 63;
    private static final int ATR = 14;

    private final ScoringProperties props;

    public BreakoutStrategy(ScoringProperties props) {
        this.props = props;
    }

    @Override
    public String name() {
        return "breakout";
    }

    @Override
    public int warmupBars() {
        return TREND + 1;
    }

    @Override
    public Decision onBar(List<PriceBar> h, Position pos) {
        int n = h.size();
        PriceBar last = h.get(n - 1);
        if (pos == null) {
            double sma200 = sma(h, n, TREND);
            if (last.close() <= sma200) {
                return Decision.hold();
            }
            double pivot = 0;
            for (int i = Math.max(0, n - 1 - PIVOT); i < n - 1; i++) {
                pivot = Math.max(pivot, h.get(i).high());
            }
            if (last.close() <= pivot) {
                return Decision.hold();
            }
            double avgVol = 0;
            for (int i = Math.max(0, n - 1 - EXIT_MA); i < n - 1; i++) {
                avgVol += h.get(i).volume();
            }
            avgVol /= Math.min(EXIT_MA, n - 1);
            if (avgVol <= 0 || last.volume() / avgVol < props.getBreakoutRvol()) {
                return Decision.hold();
            }
            double atr = atr(h);
            double atrStop = last.close() - props.getStopAtrMultiple() * atr;
            double pctStop = last.close() * (1 - props.getMaxLossPct() / 100.0);
            return Decision.enter(Math.max(atrStop, pctStop),
                    String.format("close %.2f above prior %d-bar high %.2f on %.2fx volume", last.close(), PIVOT, pivot,
                            last.volume() / avgVol));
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

    /** Wilder ATR(14) on true range, seeded with the mean of the first 14 TRs. */
    private static double atr(List<PriceBar> h) {
        int n = h.size();
        double[] tr = new double[n - 1];
        for (int i = 1; i < n; i++) {
            PriceBar b = h.get(i);
            PriceBar p = h.get(i - 1);
            tr[i - 1] = Math.max(b.high() - b.low(),
                    Math.max(Math.abs(b.high() - p.close()), Math.abs(b.low() - p.close())));
        }
        double atr = 0;
        for (int i = 0; i < Math.min(ATR, tr.length); i++) {
            atr += tr[i];
        }
        atr /= Math.min(ATR, tr.length);
        for (int i = ATR; i < tr.length; i++) {
            atr = (atr * (ATR - 1) + tr[i]) / ATR;
        }
        return atr;
    }
}
