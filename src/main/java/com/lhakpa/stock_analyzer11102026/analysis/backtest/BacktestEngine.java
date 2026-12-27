package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic single-position backtest over stored daily bars.
 * Signals evaluate on a bar's close and execute at the next bar's open (no lookahead).
 * Stops execute intra-bar from the entry bar onward; a gap through the stop fills at the open (conservative).
 * Commissions (costBps) and slippage (slippageBps) are modeled on every fill; equity is tracked as
 * cash + shares. Buy-hold over the evaluated window is reported for comparison.
 * Historical simulation only — not a prediction.
 */
public class BacktestEngine {

    /** Position sizing policy. */
    public enum Sizing {
        /** Legacy behavior: entire equity into every position. */
        ALL_IN,
        /** Risk {@code riskPct} of equity to the entry stop distance; position value capped at equity. */
        RISK_BASED
    }

    public BacktestResult run(String symbol, List<PriceBar> bars, BacktestStrategy strategy) {
        return run(symbol, bars, strategy, 0);
    }

    /** Legacy signature: cost only, all-in sizing, no slippage. */
    public BacktestResult run(String symbol, List<PriceBar> bars, BacktestStrategy strategy, double costBps) {
        return run(symbol, bars, strategy, costBps, 0, Sizing.ALL_IN, 0);
    }

    /**
     * @param costBps     commission per side in basis points (multiplicative)
     * @param slippageBps adverse fill-price slippage per side in basis points
     * @param sizing      ALL_IN or RISK_BASED
     * @param riskPct     fraction of equity risked per trade when RISK_BASED (e.g. 0.01 = 1%)
     */
    public BacktestResult run(String symbol, List<PriceBar> bars, BacktestStrategy strategy,
                              double costBps, double slippageBps, Sizing sizing, double riskPct) {
        double costFactor = 1 - costBps / 10_000.0;
        double slipIn = 1 + slippageBps / 10_000.0;   // buys fill worse
        double slipOut = 1 - slippageBps / 10_000.0;  // sells fill worse
        List<BacktestResult.Trade> trades = new ArrayList<>();
        List<Double> equityCurve = new ArrayList<>();
        List<String> notes = new ArrayList<>(List.of(
                "Signals on close, fills at next open; gaps through stops fill at the open",
                sizing == Sizing.RISK_BASED
                        ? "Risk-based sizing: " + (riskPct * 100) + "% of equity risked to stop distance, capped at equity"
                        : "All-in position sizing",
                "Costs: " + costBps + "bps/side commission + " + slippageBps + "bps/side slippage; no dividends",
                "Buy-hold baseline runs from the first evaluated bar close to the last close"));

        int warmup = Math.min(Math.max(strategy.warmupBars(), 1), Math.max(bars.size() - 1, 1));
        if (bars.size() <= warmup) {
            notes.add("Insufficient history for the strategy warm-up; no signals evaluated");
            return build(symbol, strategy, bars, trades, 0, 0, 0, notes, 0, List.of(), 0,
                    costBps, slippageBps, sizing);
        }

        double cash = 1.0;              // normalized starting equity
        double shares = 0;
        double equity = 1.0;
        double peak = 1.0;
        double maxDd = 0;
        int inDays = 0, evalDays = 0;
        BacktestStrategy.Position pos = null;

        for (int i = warmup; i < bars.size(); i++) {
            PriceBar cur = bars.get(i);
            evalDays++;
            if (pos != null) {
                inDays++;
                if (cur.low() <= pos.stop()) { // intra-bar stop; gap fills at the open
                    double fill = Math.min(pos.stop(), cur.open()) * slipOut;
                    equity = record(trades, pos, fill, cur, "STOP", "low touched stop " + fmt(pos.stop()),
                            shares, cash, costFactor);
                    cash = equity;
                    shares = 0;
                    pos = null;
                    peak = Math.max(peak, equity);
                    maxDd = Math.min(maxDd, equity / peak - 1);
                    equityCurve.add(equity);
                    continue;
                }
                equity = cash + shares * cur.close(); // mark open position at close
            }
            if (i == bars.size() - 1) { // a signal on the last bar cannot execute
                if (pos != null) {
                    equity = record(trades, pos, cur.close() * slipOut, cur, "END_OF_DATA",
                            "series ended with an open position", shares, cash, costFactor);
                    pos = null;
                }
                peak = Math.max(peak, equity);
                maxDd = Math.min(maxDd, equity / peak - 1);
                equityCurve.add(equity); // the last bar belongs in Sharpe, CAGR and drawdown
                break;
            }
            BacktestStrategy.Decision d = strategy.onBar(bars.subList(0, i + 1), pos);
            PriceBar next = bars.get(i + 1);
            double entryStop = d.stopPrice() != null ? d.stopPrice() : 0;
            boolean gapsBelowStop = sizing == Sizing.RISK_BASED && entryStop > 0
                    && next.open() * slipIn <= entryStop; // no risk distance to size against
            if (pos == null && d.action() == BacktestStrategy.Action.ENTER && !gapsBelowStop) {
                double stop = entryStop;
                double fill = next.open() * slipIn;
                double invest = equity;
                if (sizing == Sizing.RISK_BASED && stop > 0 && fill > stop) {
                    double riskCapital = equity * riskPct;
                    invest = Math.min(equity, riskCapital * fill / (fill - stop));
                }
                cash = equity - invest;                     // uninvested cash stays idle
                shares = (invest * costFactor) / fill;      // commission paid on invested notional
                pos = new BacktestStrategy.Position(fill, next.date(), i + 1, stop);
                equity = cash + shares * fill;
                if (next.low() <= stop) { // stop hit on the entry bar itself
                    double stopFill = Math.min(stop, next.open()) * slipOut;
                    equity = record(trades, pos, stopFill, next, "STOP", "low touched stop " + fmt(stop),
                            shares, cash, costFactor);
                    cash = equity;
                    shares = 0;
                    pos = null;
                }
            } else if (pos != null && d.action() == BacktestStrategy.Action.EXIT) {
                double fill = next.open() * slipOut;
                equity = record(trades, pos, fill, next, "SIGNAL_EXIT", d.reason(), shares, cash, costFactor);
                cash = equity;
                shares = 0;
                pos = null;
            }
            peak = Math.max(peak, equity);
            maxDd = Math.min(maxDd, equity / peak - 1);
            equityCurve.add(equity);
        }

        double buyHold = (bars.get(bars.size() - 1).close() / bars.get(warmup).close() - 1) * 100;
        double exposure = evalDays == 0 ? 0 : inDays * 100.0 / evalDays;
        return build(symbol, strategy, bars, trades, (equity - 1) * 100, maxDd * 100, exposure,
                notes, buyHold, equityCurve, warmup, costBps, slippageBps, sizing);
    }

    /**
     * Sell {@code shares} at {@code fill}: cash returned = idle cash + proceeds minus exit commission.
     * The trade's return is net of commission on both sides, like total return.
     */
    private static double record(List<BacktestResult.Trade> trades, BacktestStrategy.Position pos, double fill,
                                 PriceBar exitBar, String reason, String basis, double shares, double cash,
                                 double costFactor) {
        double risk = pos.entryPrice() - pos.stop();
        trades.add(new BacktestResult.Trade(pos.entryDate(), pos.entryPrice(), exitBar.date(), fill, pos.stop(),
                r2((fill * costFactor * costFactor / pos.entryPrice() - 1) * 100), risk <= 0 ? 0 : r2((fill - pos.entryPrice()) / risk),
                (int) (exitBar.date().toEpochDay() - pos.entryDate().toEpochDay()), reason, basis));
        return cash + shares * fill * costFactor;
    }

    private static BacktestResult build(String symbol, BacktestStrategy strategy, List<PriceBar> bars,
                                        List<BacktestResult.Trade> trades, double totalReturnPct, double maxDdPct,
                                        double exposurePct, List<String> notes, double buyHoldPct,
                                        List<Double> equityCurve, int warmup, double costBps,
                                        double slippageBps, Sizing sizing) {
        int n = trades.size();
        double wins = trades.stream().filter(t -> t.returnPct() > 0).count();
        double avg = n == 0 ? 0 : trades.stream().mapToDouble(BacktestResult.Trade::returnPct).average().orElse(0);
        double med = median(trades.stream().map(BacktestResult.Trade::returnPct).sorted().toList());
        double avgR = n == 0 ? 0 : trades.stream().mapToDouble(BacktestResult.Trade::rMultiple).average().orElse(0);
        double grossWin = trades.stream().mapToDouble(BacktestResult.Trade::returnPct).filter(v -> v > 0).sum();
        double grossLoss = -trades.stream().mapToDouble(BacktestResult.Trade::returnPct).filter(v -> v < 0).sum();
        Double sharpe = sharpe(equityCurve);
        Double cagr = cagr(equityCurve, bars.size() - warmup);
        return new BacktestResult(symbol, strategy.name(),
                bars.isEmpty() ? null : bars.get(0).date(), bars.isEmpty() ? null : bars.get(bars.size() - 1).date(),
                bars.size(), List.copyOf(trades),
                n == 0 ? null : r2(wins / n * 100), n == 0 ? null : r2(avg), n == 0 ? null : r2(med),
                n == 0 ? null : r2(avgR),
                r2(totalReturnPct), r2(maxDdPct),
                grossLoss <= 0 ? null : r2(grossWin / grossLoss), r2(buyHoldPct),
                sharpe, cagr, r2(exposurePct), costBps, slippageBps, sizing.name(), List.copyOf(notes));
    }

    private static double median(List<Double> sorted) {
        if (sorted.isEmpty()) {
            return 0;
        }
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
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
