package com.lhakpa.stock_analyzer11102026.analysis.market;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntToDoubleFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class MarketBreadthCalculatorTest {

    static final LocalDate START = LocalDate.of(2025, 1, 1);
    final MarketBreadthCalculator calc = new MarketBreadthCalculator();

    /** Consecutive calendar-day bars; close given by index. */
    static List<PriceBar> series(int n, IntToDoubleFunction close) {
        List<PriceBar> bars = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double c = close.applyAsDouble(i);
            bars.add(new PriceBar(START.plusDays(i), c, c, c, c, 1_000));
        }
        return bars;
    }

    static LocalDate day(int i) {
        return START.plusDays(i);
    }

    @Test
    void countsTrendParticipationAdvancesAndNewHighsWithDenominators() {
        Map<String, List<PriceBar>> data = new LinkedHashMap<>();
        data.put("UP", series(300, i -> 10 + i));            // above both SMAs, advancing, new 52w high
        data.put("DOWN", series(300, i -> 400 - i));         // below both, declining, new 52w low
        data.put("FLAT", series(300, i -> 50));              // unchanged, not above (equal) either SMA
        data.put("SHORT", series(60, i -> 10 + i).subList(0, 60)); // has bars but ends early → stale

        MarketBreadth b = calc.compute(data, day(299), "TEST");

        assertThat(b.asOf()).isEqualTo(day(299));
        assertThat(b.universeSize()).isEqualTo(4);
        assertThat(b.measured()).isEqualTo(3);
        assertThat(b.excludedNoBarOnDate()).containsExactly("SHORT");
        assertThat(b.advancers()).isEqualTo(1);
        assertThat(b.decliners()).isEqualTo(1);
        assertThat(b.unchanged()).isEqualTo(1);
        assertThat(b.sma50Eligible()).isEqualTo(3);
        assertThat(b.pctAboveSma50()).isCloseTo(100.0 / 3, within(1e-9));
        assertThat(b.sma200Eligible()).isEqualTo(3);
        assertThat(b.pctAboveSma200()).isCloseTo(100.0 / 3, within(1e-9));
        assertThat(b.highLowEligible()).isEqualTo(3);
        assertThat(b.newHighs52w()).isEqualTo(1);
        assertThat(b.newLows52w()).isEqualTo(1);
        assertThat(b.universeLabel()).isEqualTo("TEST");
    }

    @Test
    void isPointInTimeAndIgnoresBarsAfterAsOf() {
        Map<String, List<PriceBar>> data = Map.of(
                "A", series(300, i -> i < 250 ? 100 + i : 100 + 250 - (i - 250) * 10));

        MarketBreadth before = calc.compute(data, day(249), "T");

        assertThat(before.asOf()).isEqualTo(day(249));
        assertThat(before.advancers()).isEqualTo(1);
        assertThat(before.pctAboveSma50()).isEqualTo(100.0);
    }

    @Test
    void symbolsWithTooFewBarsAreLeftOutOfLongWindowDenominators() {
        Map<String, List<PriceBar>> data = new LinkedHashMap<>();
        data.put("LONG", series(300, i -> 10 + i));
        data.put("YOUNG", series(300, i -> 10 + i).subList(200, 300)); // 100 bars ending on asOf

        MarketBreadth b = calc.compute(data, day(299), "T");

        assertThat(b.measured()).isEqualTo(2);
        assertThat(b.sma50Eligible()).isEqualTo(2);
        assertThat(b.sma200Eligible()).isEqualTo(1);
        assertThat(b.highLowEligible()).isEqualTo(1);
        assertThat(b.pctAboveSma200()).isEqualTo(100.0);
    }

    @Test
    void defaultsToLatestDateAndHandlesEmptyInput() {
        Map<String, List<PriceBar>> data = Map.of("A", series(10, i -> 10 + i));
        assertThat(calc.compute(data, null, "T").asOf()).isEqualTo(day(9));

        MarketBreadth empty = calc.compute(Map.of(), null, "T");
        assertThat(empty.asOf()).isNull();
        assertThat(empty.measured()).isZero();
        assertThat(empty.pctAboveSma50()).isNull();
        assertThat(empty.advanceDeclineRatio()).isNull();
    }
}
