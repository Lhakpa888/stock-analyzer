package com.lhakpa.stock_analyzer11102026.provider.support;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.testsupport.TestSeries;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DataQualityValidatorTest {

    final DataQualityValidator validator = new DataQualityValidator(new ScoringProperties());

    @Test
    void cleanRecentSeriesHasNoWarnings() {
        PriceSeries s = TestSeries.trend("X", 30, 50, 0.1, 1000);
        DataQualityValidator.Result r = validator.validate(s, s.last().date().plusDays(1));
        assertThat(r.warnings()).isEmpty();
        assertThat(r.stale()).isFalse();
        assertThat(r.series().size()).isEqualTo(30);
    }

    @Test
    void dropsInvalidBarsAndReportsThem() {
        PriceSeries s = TestSeries.trend("X", 10, 50, 0.1, 1000);
        List<PriceBar> bars = new ArrayList<>(s.bars());
        PriceBar b = bars.get(5);
        bars.set(5, new PriceBar(b.date(), b.open(), b.low() - 1, b.high() + 1, b.close(), b.volume()));
        DataQualityValidator.Result r = validator.validate(new PriceSeries("X", Timeframe.DAILY, bars, null),
                s.last().date());
        assertThat(r.series().size()).isEqualTo(9);
        assertThat(r.warnings()).anyMatch(w -> w.contains("1 invalid"));
    }

    @Test
    void flagsStaleData() {
        PriceSeries s = TestSeries.trend("X", 10, 50, 0.1, 1000);
        DataQualityValidator.Result r = validator.validate(s, s.last().date().plusDays(30));
        assertThat(r.stale()).isTrue();
        assertThat(r.warnings()).anyMatch(w -> w.toLowerCase().contains("stale"));
    }

    @Test
    void flagsPossibleUnadjustedSplit() {
        PriceSeries s = TestSeries.trend("X", 10, 100, 0.0, 1000);
        PriceSeries split = TestSeries.append(s, 50, 50.5, 49.5, 50, 2000);
        DataQualityValidator.Result r = validator.validate(split, split.last().date());
        assertThat(r.warnings()).anyMatch(w -> w.contains("split") && w.contains("2:1"));
    }

    @Test
    void emptySeriesIsReported() {
        PriceSeries s = new PriceSeries("X", Timeframe.DAILY, List.of(), null);
        assertThat(validator.validate(s, LocalDate.of(2026, 11, 10)).warnings()).anyMatch(w -> w.contains("No price"));
    }
}
