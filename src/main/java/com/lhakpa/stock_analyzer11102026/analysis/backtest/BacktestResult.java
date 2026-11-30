package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import java.time.LocalDate;
import java.util.List;

/** Backtest outcome for one symbol. Not a prediction of future performance; simulation rules are deterministic. */
public record BacktestResult(
        String symbol,
        String strategy,
        LocalDate from,
        LocalDate asOf,
        int bars,
        List<Trade> trades,
        Double winRatePct,
        Double avgReturnPct,
        Double medianReturnPct,
        Double avgR,
        Double totalReturnPct,
        Double maxDrawdownPct,
        Double profitFactor,
        Double buyHoldReturnPct,
        Double sharpeRatio,
        Double cagrPct,
        Double exposurePct,       // fraction of evaluated days spent in a position
        double costBps,
        double slippageBps,
        String sizing,            // ALL_IN | RISK_BASED
        List<String> notes) {

    public record Trade(LocalDate entryDate, double entryPrice, LocalDate exitDate, double exitPrice,
                        double stopPrice, double returnPct, double rMultiple, int holdingDays,
                        String exitReason, String exitBasis) {
    }
}
