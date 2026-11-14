package com.lhakpa.stock_analyzer11102026.analysis.technical;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.testsupport.TestSeries;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class TechnicalAnalyzerTest {

    private final TechnicalAnalyzer analyzer = new TechnicalAnalyzer(new ScoringProperties());

    @Test
    void uptrendHasAlignedMovingAveragesAndRisingLongAverage() {
        TechnicalSnapshot s = analyzer.analyze(TestSeries.trend("UP", 300, 50, 0.2, 1_000_000));

        assertThat(s.lastClose()).isGreaterThan(s.smaShort());
        assertThat(s.smaShort()).isGreaterThan(s.smaMid());
        assertThat(s.smaMid()).isGreaterThan(s.smaLong());
        assertThat(s.smaLongRising()).isTrue();
        assertThat(s.rsi14()).isGreaterThan(50);
        assertThat(s.newHigh52w()).isTrue();
        assertThat(s.perf3mPct()).isPositive();
        assertThat(s.warnings()).isEmpty();
    }

    @Test
    void insufficientHistoryLeavesLongAverageUndefinedAndFlagsWarning() {
        TechnicalSnapshot s = analyzer.analyze(TestSeries.trend("NEW", 100, 50, 0.2, 1_000_000));

        assertThat(s.smaLong()).isNull();
        assertThat(s.pattern()).isEqualTo(SetupPattern.INSUFFICIENT_DATA);
        assertThat(s.warnings()).anyMatch(w -> w.contains("220"));
    }

    @Test
    void breakoutAbovePivotOnHeavyVolumeIsConfirmed() {
        PriceSeries base = TestSeries.flat("BRK", 260, 1_000_000);
        TechnicalSnapshot s = analyzer.analyze(TestSeries.append(base, 100.6, 104.5, 100.5, 104, 3_000_000));

        assertThat(s.pivot()).isEqualTo(101.0);
        assertThat(s.relativeVolume()).isCloseTo(3.0, within(1e-9));
        assertThat(s.pattern()).isEqualTo(SetupPattern.BREAKOUT_CONFIRMED);
    }

    @Test
    void breakoutWithoutVolumeIsUnconfirmed() {
        PriceSeries base = TestSeries.flat("BRK", 260, 1_000_000);
        TechnicalSnapshot s = analyzer.analyze(TestSeries.append(base, 100.6, 104.5, 100.5, 104, 1_000_000));

        assertThat(s.pattern()).isEqualTo(SetupPattern.BREAKOUT_UNCONFIRMED);
    }

    @Test
    void weeklyTimeframeUsesWeeklyMovingAverages() {
        PriceSeries weekly = TestSeries.trend("W", 300, 50, 0.2, 1_000_000).toWeekly();
        TechnicalSnapshot s = analyzer.analyze(weekly);

        assertThat(s.timeframe()).isEqualTo(Timeframe.WEEKLY);
        assertThat(s.barCount()).isEqualTo(weekly.size());
        assertThat(s.smaLong()).isNotNull();
    }

    @Test
    void countsDistributionDaysInWindow() {
        PriceSeries s = TestSeries.appendDistribution(TestSeries.flat("D", 260, 1_000_000), 4, 1.0);
        TechnicalSnapshot snap = analyzer.analyze(s);
        assertThat(snap.distributionDays25()).isGreaterThanOrEqualTo(4);
    }
}
