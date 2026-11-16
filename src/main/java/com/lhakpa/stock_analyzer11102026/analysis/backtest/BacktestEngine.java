package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic single-position backtest over stored daily bars.
 * Signals evaluate on a bar's close and execute at the next bar's open (no lookahead).
 * Stops execute intra-bar from the entry bar onward; a gap through the stop fills at the open (conservative).
 * Sizing is all-in equity; commissions and dividends are not modeled. Buy-hold over the evaluated window is reported
 * for comparison. Historical simulation only — not a prediction.
 */
public class BacktestEngine {

    public BacktestResult run(String symbol, List<PriceBar> bars, BacktestStrategy strategy) {
        return run(symbol, bars, strategy, 0);
    }

    /**
     * {@code costBps} = round-trip cost in basis points per side, applied multiplicatively at each
     * entry and exit fill (e.g. 5 = 5bp per side, 10bp round trip). The daily equity curve is
     * retained to compute Sharpe and CAGR.
     */
    public BacktestResult run(String symbol, List<PriceBar> bars, BacktestStrategy strategy, double costBps) {
        double costFactor = 1 - costBps / 10_000.0;
        List<BacktestResult.Trade> trades = new ArrayList<>();
        List<Double> equityCurve = new ArrayList<>();
        List<String> notes = new ArrayList<>(List.of(
                "Signals on close, fills at next open; gaps through stops fill at the open",
                "All-in position sizing; no commissions, dividends or slippage model",
                "Buy-hold baseline runs from the first evaluated bar close to the last close"));

        int warmup = Math.min(Math.max(strategy.warmupBars(), 1), Math.max(bars.size() - 1, 1));
        if (bars.size() <= warmup) {
            notes.add("Insufficient history for the strategy warm-up; no signals evaluated");
            return build(symbol, strategy, bars, trades, 0, 0, notes, 0, List.of(), 0, costBps);
        }

        double equity = 1.0;
        double peak = 1.0;
        double maxDd = 0;
        BacktestStrategy.Position pos = null;
        double shares = 0;

        for (int i = warmup; i < bars.size(); i++) {
            PriceBar cur = bars.get(i);
            if (pos != null) {
                if (cur.low() <= pos.stop()) { // intra-bar stop; gap fills at the open
                    double fill = Math.min(pos.stop(), cur.open());
                    equity = record(trades, pos, fill, cur, "STOP", "low touched stop " + fmt(pos.stop()), shares, costFactor);
                    pos = null;
                    shares = 0;
                    peak = Math.max(peak, equity);
                    maxDd = Math.min(maxDd, equity / peak - 1);
                    continue;
                }
                equity = shares * cur.close(); // mark open position at close
            }
            if (i == bars.size() - 1) {
                break; // a signal on the last bar cannot execute
            }
            BacktestStrategy.Decision d = strategy.onBar(bars.subList(0, i + 1), pos);
            PriceBar next = bars.get(i + 1);
            if (pos == null && d.action() == BacktestStrategy.Action.ENTER) {
                double stop = d.stopPrice() != null ? d.stopPrice() : 0;
                equity *= costFactor; // entry commission/slippage
                shares = equity / next.open();
                pos = new BacktestStrategy.Position(next.open(), next.date(), i + 1, stop);
                if (next.low() <= stop) { // stop hit on the entry bar itself
                    equity = record(trades, pos, Math.min(stop, next.open()), next, "STOP",
                            "low touched stop " + fmt(stop), shares, costFactor);
                    pos = null;
                    shares = 0;
                }
            } else if (pos != null && d.action() == BacktestStrategy.Action.EXIT) {
                equity = record(trades, pos, next.open(), next, "SIGNAL_EXIT", d.reason(), shares, costFactor);
                pos = null;
                shares = 0;
            }
            peak = Math.max(peak, equity);
            maxDd = Math.min(maxDd, equity / peak - 1);
            equityCurve.add(equity);
        }

        if (pos != null) {
            PriceBar last = bars.get(bars.size() - 1);
            equity = record(trades, pos, last.close(), last, "END_OF_DATA",
                    "series ended with an open position", shares, costFactor);
        }

        double buyHold = (bars.get(bars.size() - 1).close() / bars.get(warmup).close() - 1) * 100;
        return build(symbol, strategy, bars, trades, (equity - 1) * 100, maxDd * 100, notes, buyHold,
                equityCurve, warmup, costBps);
    }

    private static double record(List<BacktestResult.Trade> trades, BacktestStrategy.Position pos, double fill,
                                 PriceBar exitBar, String reason, String basis, double shares, double costFactor) {
        double risk = pos.entryPrice() - pos.stop();
        trades.add(new BacktestResult.Trade(pos.entryDate(), pos.entryPrice(), exitBar.date(), fill, pos.stop(),
                r2((fill / pos.entryPrice() - 1) * 100), risk <= 0 ? 0 : r2((fill - pos.entryPrice()) / risk),
                (int) (exitBar.date().toEpochDay() - pos.entryDate().toEpochDay()), reason, basis));
        return shares * fill * costFactor; // exit commission/slippage
    }

    private static BacktestResult build(String symbol, BacktestStrategy strategy, List<PriceBar> bars,
                                        List<BacktestResult.Trade> trades, double totalReturnPct, double maxDdPct,
                                        List<String> notes, double buyHoldPct, List<Double> equityCurve,
                                        int warmup, double costBps) {
        int n = trades.size();
        double wins = trades.stream().filter(t -> t.returnPct() > 0).count();
        double avg = n == 0 ? 0 : trades.stream().mapToDouble(BacktestResult.Trade::returnPct).average().orElse(0);
        double avgR = n == 0 ? 0 : trades.stream().mapToDouble(BacktestResult.Trade::rMultiple).average().orElse(0);
        double grossWin = trades.stream().mapToDouble(BacktestResult.Trade::returnPct).filter(v -> v > 0).sum();
        double grossLoss = -trades.stream().mapToDouble(BacktestResult.Trade::returnPct).filter(v -> v < 0).sum();
        Double sharpe = sharpe(equityCurve);
        Double cagr = cagr(equityCurve, bars.size() - warmup);
        return new BacktestResult(symbol, strategy.name(),
                bars.isEmpty() ? null : bars.get(0).date(), bars.isEmpty() ? null : bars.get(bars.size() - 1).date(),
                bars.size(), List.copyOf(trades),
                n == 0 ? null : r2(wins / n * 100), n == 0 ? null : r2(avg), n == 0 ? null : r2(avgR),
                r2(totalReturnPct), r2(maxDdPct),
                grossLoss <= 0 ? null : r2(grossWin / grossLoss), r2(buyHoldPct),
                sharpe, cagr, costBps, List.copyOf(notes));
    }

    /** Annualized Sharpe from the daily equity curve (sqrt-252 scaling, excess over 0%). */
    private static Double sharpe(List<Double> curve) {
        if (curve.size() < 20) {
            return null;
        }
        double[] rets = new double[curve.size() - 1];
        for (int i = 1; i < curve.size(); i++) {
            rets[i - 1] = curve.get(i) / curve.get(i - 1) - 1;
        }
        double mean = 0;
        for (double r : rets) {
            mean += r;
        }
        mean /= rets.length;
        double var = 0;
        for (double r : rets) {
            var += (r - mean) * (r - mean);
        }
        double sd = Math.sqrt(var / rets.length);
        return sd <= 0 ? null : Math.round(mean / sd * Math.sqrt(252) * 100.0) / 100.0;
    }

    /** CAGR over the evaluated window (252 trading days/year). */
    private static Double cagr(List<Double> curve, int days) {
        if (curve.isEmpty() || days <= 0 || curve.get(curve.size() - 1) <= 0) {
            return null;
        }
        double total = curve.get(curve.size() - 1);
        return Math.round((Math.pow(total, 252.0 / days) - 1) * 10000.0) / 100.0;
    }

    private static String fmt(double v) {
        return String.format("%.2f", v);
    }

    private static double r2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
