package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.testsupport.TestSeries;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class BacktestEngineTest {

    private final ScoringProperties props = new ScoringProperties();
    private final BacktestEngine engine = new BacktestEngine();

    /** Flat bars: open=close=100, high=100.5, low=99.5 (TR = 1.0), volume 1M. ATR(14) = 1.0. */
    static List<PriceBar> flat(int n) {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = TestSeries.START;
        for (int i = 0; i < n; i++) {
            bars.add(new PriceBar(d, 100, 100.5, 99.5, 100, 1_000_000));
            d = TestSeries.nextWeekday(d);
        }
        return bars;
    }

    static PriceBar bar(List<PriceBar> bars, double o, double h, double l, double c, long v) {
        return new PriceBar(TestSeries.nextWeekday(bars.get(bars.size() - 1).date()), o, h, l, c, v);
    }

    @Test
    void breakoutEntersAtNextOpenAndStopsOutAtStopPrice() {
        List<PriceBar> bars = flat(220);
        // breakout bar: close 105 > prior-50 high (100.5), close > SMA200 (~100), rvol 3x >= 1.5
        bars.add(bar(bars, 101, 106, 100.5, 105, 3_000_000));
        // entry bar: filled at open 105.5; low 104 does not hit stop
        bars.add(bar(bars, 105.5, 106, 104, 105.5, 1_500_000));
        // stop bar: low 100 breaches the stop (signal close 105 - 1.5*ATR≈1.0 ≈ 103.5)
        bars.add(bar(bars, 104, 104.5, 100, 101, 1_000_000));

        BacktestResult r = engine.run("TST", bars, new BreakoutStrategy(props));

        assertThat(r.trades()).hasSize(1);
        BacktestResult.Trade t = r.trades().get(0);
        assertThat(t.entryPrice()).isCloseTo(105.5, within(1e-9));
        assertThat(t.exitReason()).isEqualTo("STOP");
        assertThat(t.exitPrice()).isEqualTo(t.stopPrice());
        assertThat(t.returnPct()).isNegative();
        assertThat(t.rMultiple()).isNegative();
    }

    @Test
    void noEntryWithoutVolumeConfirmation() {
        List<PriceBar> bars = flat(220);
        bars.add(bar(bars, 101, 106, 100.5, 105, 1_000_000)); // rvol 1.0 < 1.5
        bars.add(bar(bars, 105.5, 106, 104, 105.5, 1_000_000));

        BacktestResult r = engine.run("TST", bars, new BreakoutStrategy(props));

        assertThat(r.trades()).isEmpty();
    }

    @Test
    void closeBelowSma50ExitsAtNextOpen() {
        List<PriceBar> bars = flat(220);
        bars.add(bar(bars, 101, 106, 100.5, 105, 3_000_000));   // signal
        bars.add(bar(bars, 105.5, 106, 104, 105.5, 1_500_000)); // entry @ 105.5
        // 40 bars at 108 lift SMA50 to ~108.6, above the ~103.4 stop
        for (int i = 0; i < 40; i++) {
            bars.add(bar(bars, 108, 109, 107, 108, 1_000_000));
        }
        // close 106 < sma50 (~108.6); low 105 stays above the stop
        bars.add(bar(bars, 107, 108, 105, 106, 1_000_000));
        bars.add(bar(bars, 105.5, 106, 104.5, 105, 1_000_000)); // exit at open 105.5

        BacktestResult r = engine.run("TST", bars, new BreakoutStrategy(props));

        assertThat(r.trades()).hasSize(1);
        BacktestResult.Trade t = r.trades().get(0);
        assertThat(t.exitReason()).isEqualTo("SIGNAL_EXIT");
        assertThat(t.exitBasis()).contains("SMA50");
        assertThat(t.exitPrice()).isCloseTo(105.5, within(1e-9));
        assertThat(t.returnPct()).isCloseTo(0, within(0.01));
    }

    @Test
    void openPositionIsClosedAtLastBar() {
        List<PriceBar> bars = flat(220);
        bars.add(bar(bars, 101, 106, 100.5, 105, 3_000_000));
        bars.add(bar(bars, 105.5, 110, 104, 108, 1_500_000)); // entry @105.5, ends here

        BacktestResult r = engine.run("TST", bars, new BreakoutStrategy(props));

        assertThat(r.trades()).hasSize(1);
        assertThat(r.trades().get(0).exitReason()).isEqualTo("END_OF_DATA");
        assertThat(r.trades().get(0).exitPrice()).isCloseTo(108, within(1e-9));
    }

    @Test
    void metricsAreComputed() {
        List<PriceBar> bars = flat(220);
        bars.add(bar(bars, 101, 106, 100.5, 105, 3_000_000));
        bars.add(bar(bars, 105.5, 112, 104, 110, 1_500_000));

        BacktestResult r = engine.run("TST", bars, new BreakoutStrategy(props));

        assertThat(r.strategy()).isEqualTo("breakout");
        assertThat(r.trades()).hasSize(1);
        assertThat(r.winRatePct()).isCloseTo(100, within(1e-9));
        assertThat(r.totalReturnPct()).isPositive();
        assertThat(r.buyHoldReturnPct()).isPositive();
        assertThat(r.maxDrawdownPct()).isLessThanOrEqualTo(0);
        assertThat(r.asOf()).isEqualTo(bars.get(bars.size() - 1).date());
    }

    @Test
    void buyHoldStrategyHasSingleOpenToCloseTrade() {
        List<PriceBar> bars = new ArrayList<>(flat(60));
        bars.add(bar(bars, 100, 105, 99, 104, 1_000_000));

        BacktestResult r = engine.run("TST", bars, new BuyHoldStrategy());

        assertThat(r.trades()).hasSize(1);
        assertThat(r.trades().get(0).exitReason()).isEqualTo("END_OF_DATA");
        assertThat(r.buyHoldReturnPct()).isGreaterThan(0);
    }

    /** Enters once on the first evaluated bar with a fixed stop, then holds. */
    static BacktestStrategy enterOnceWithStop(double stop) {
        return new BacktestStrategy() {
            @Override
            public String name() {
                return "enter_once";
            }

            @Override
            public int warmupBars() {
                return 1;
            }

            @Override
            public Decision onBar(List<PriceBar> history, Position position) {
                return position == null && history.size() == 2 ? Decision.enter(stop, "test") : Decision.hold();
            }
        };
    }

    @Test
    void riskBasedEntryThatGapsBelowTheStopIsSkippedNotSizedAllIn() {
        List<PriceBar> bars = new ArrayList<>(flat(2));
        bars.add(bar(bars, 90, 91, 89, 90, 1_000_000));   // next open 90 gaps below the 95 stop
        bars.add(bar(bars, 90, 91, 89, 90, 1_000_000));

        BacktestResult r = engine.run("TST", bars, enterOnceWithStop(95), 5, 0,
                BacktestEngine.Sizing.RISK_BASED, 0.01);

        assertThat(r.trades()).isEmpty();
        assertThat(r.totalReturnPct()).isCloseTo(0, within(1e-9));
    }

    @Test
    void tradeReturnsAreNetOfCommission() {
        List<PriceBar> bars = new ArrayList<>(flat(3)); // enter at 100, END_OF_DATA at 100
        BacktestResult r = engine.run("TST", bars, enterOnceWithStop(50), 50, 0,
                BacktestEngine.Sizing.ALL_IN, 0);

        assertThat(r.trades()).hasSize(1);
        // flat price, 50 bps per side: the round trip loses about 1%, which total return already shows
        assertThat(r.trades().get(0).returnPct()).isCloseTo(r.totalReturnPct(), within(0.01));
        assertThat(r.trades().get(0).returnPct()).isNegative();
        assertThat(r.winRatePct()).isZero();
    }

    @Test
    void equityCurveIncludesTheLastBarSoCagrMatchesTotalReturn() {
        List<PriceBar> bars = new ArrayList<>(flat(3)); // buy-hold enters at the open of bar 2 (100)
        for (int i = 0; i < 300; i++) { // then 300 bars at 110
            bars.add(bar(bars, 110, 110.5, 109.5, 110, 1_000_000));
        }
        bars.add(bar(bars, 110, 120.5, 109.5, 120, 1_000_000)); // the last bar moves equity
        BacktestResult r = engine.run("TST", bars, new BuyHoldStrategy());

        int days = bars.size() - Math.max(new BuyHoldStrategy().warmupBars(), 1);
        double expectedCagr = (Math.pow(1 + r.totalReturnPct() / 100, 252.0 / days) - 1) * 100;
        assertThat(r.cagrPct()).isCloseTo(expectedCagr, within(0.01));
    }
}
