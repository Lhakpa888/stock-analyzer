package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.util.List;

/** Baseline: enter once at the first evaluated open, hold to the end of the data. */
public class BuyHoldStrategy implements BacktestStrategy {

    @Override
    public String name() {
        return "buyhold";
    }

    @Override
    public int warmupBars() {
        return 1;
    }

    @Override
    public Decision onBar(List<PriceBar> history, Position position) {
        return position == null ? Decision.enter(0, "buy and hold baseline") : Decision.hold();
    }
}
