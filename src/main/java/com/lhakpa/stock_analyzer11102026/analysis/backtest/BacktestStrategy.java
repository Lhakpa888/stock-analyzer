package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.time.LocalDate;
import java.util.List;

/**
 * Point-in-time strategy evaluated on stored daily bars. {@link #onBar} sees history only up to and including the
 * signal bar; the engine executes the decision at the next bar's open, so no lookahead is possible.
 */
public interface BacktestStrategy {

    String name();

    /** Minimum bars of history required before the first signal is evaluated. */
    int warmupBars();

    Decision onBar(List<PriceBar> history, Position position);

    enum Action { ENTER, EXIT, HOLD }

    /** {@code stopPrice} applies to ENTER; the engine enforces it intra-bar from the entry bar onward. */
    record Decision(Action action, Double stopPrice, String reason) {
        public static Decision hold() {
            return new Decision(Action.HOLD, null, null);
        }

        public static Decision enter(double stopPrice, String reason) {
            return new Decision(Action.ENTER, stopPrice, reason);
        }

        public static Decision exit(String reason) {
            return new Decision(Action.EXIT, null, reason);
        }
    }

    record Position(double entryPrice, LocalDate entryDate, int entryIndex, double stop) {
    }
}
