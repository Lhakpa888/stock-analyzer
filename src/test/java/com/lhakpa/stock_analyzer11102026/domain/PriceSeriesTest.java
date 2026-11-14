package com.lhakpa.stock_analyzer11102026.domain;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PriceSeriesTest {

    private static PriceBar bar(String d, double o, double h, double l, double c, long v) {
        return new PriceBar(LocalDate.parse(d), o, h, l, c, v);
    }

    @Test
    void aggregatesDailyBarsIntoWeeklyBars() {
        PriceSeries daily = new PriceSeries("X", Timeframe.DAILY, List.of(
                bar("2026-11-02", 10, 11, 9, 10.5, 100),
                bar("2026-11-04", 10.5, 13, 10, 12, 200),
                bar("2026-11-06", 12, 12.5, 8, 9, 300),
                bar("2026-11-09", 9, 10, 8.5, 9.5, 50)), null);

        PriceSeries weekly = daily.toWeekly();

        assertThat(weekly.timeframe()).isEqualTo(Timeframe.WEEKLY);
        assertThat(weekly.bars()).containsExactly(
                bar("2026-11-06", 10, 13, 8, 9, 600),
                bar("2026-11-09", 9, 10, 8.5, 9.5, 50));
    }

    @Test
    void rejectsUnorderedBars() {
        assertThatThrownBy(() -> new PriceSeries("X", Timeframe.DAILY, List.of(
                bar("2026-11-03", 1, 1, 1, 1, 1), bar("2026-11-02", 1, 1, 1, 1, 1)), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void upToExcludesFutureBars() {
        PriceSeries s = new PriceSeries("X", Timeframe.DAILY, List.of(
                bar("2026-11-02", 1, 1, 1, 1, 1), bar("2026-11-03", 1, 1, 1, 1, 1)), null);
        assertThat(s.upTo(LocalDate.parse("2026-11-02")).size()).isEqualTo(1);
    }

    @Test
    void barValidityRejectsInconsistentOhlc() {
        assertThat(bar("2026-11-02", 10, 9, 11, 10, 1).isValid()).isFalse();
        assertThat(bar("2026-11-02", 10, 11, 9, 0, 1).isValid()).isFalse();
        assertThat(bar("2026-11-02", 10, 11, 9, 10, -1).isValid()).isFalse();
        assertThat(bar("2026-11-02", 10, 11, 9, 10, 1).isValid()).isTrue();
    }
}
