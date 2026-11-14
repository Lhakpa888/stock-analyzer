package com.lhakpa.stock_analyzer11102026.analysis.technical;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.testsupport.TestSeries;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class TradeSetupEvaluatorTest {

    private final ScoringProperties props = new ScoringProperties();
    private final TechnicalAnalyzer analyzer = new TechnicalAnalyzer(props);
    private final TradeSetupEvaluator evaluator = new TradeSetupEvaluator(props);

    private TradeSetup breakoutTo(double close, long volume) {
        PriceSeries base = TestSeries.flat("BRK", 260, 1_000_000);
        return evaluator.evaluate(analyzer.analyze(TestSeries.append(base, 100.6, close + 0.5, 100.5, close, volume)));
    }

    @Test
    void confirmedBreakoutProducesEntryAtPivotWithStopAndScenarios() {
        TradeSetup t = breakoutTo(104, 3_000_000);

        assertThat(t.status()).isEqualTo(TradeSetup.Status.VALID);
        assertThat(t.entry()).isEqualTo(101.0);
        assertThat(t.stop()).isLessThan(t.entry());
        assertThat(t.stop()).isGreaterThanOrEqualTo(101.0 * 0.92 - 1e-9);
        assertThat(t.riskPerShare()).isCloseTo(t.entry() - t.stop(), within(0.011));
        assertThat(t.scenarios()).anySatisfy(s -> {
            assertThat(s.label()).contains("2R");
            assertThat(s.riskReward()).isCloseTo(2.0, within(1e-9));
        });
        assertThat(t.extended()).isFalse();
    }

    @Test
    void breakoutFarAbovePivotIsFlaggedExtended() {
        TradeSetup t = breakoutTo(107, 3_000_000);

        assertThat(t.extended()).isTrue();
        assertThat(t.distanceFromEntryPct()).isGreaterThan(5.0);
        assertThat(t.notes()).anyMatch(n -> n.toLowerCase().contains("extended"));
    }

    @Test
    void breakoutWithoutVolumeConfirmationIsRejected() {
        TradeSetup t = breakoutTo(104, 1_000_000);

        assertThat(t.status()).isEqualTo(TradeSetup.Status.REJECTED);
        assertThat(t.notes()).anyMatch(n -> n.toLowerCase().contains("volume"));
        assertThat(t.entry()).isNull();
    }

    @Test
    void insufficientHistoryIsRejected() {
        TradeSetup t = evaluator.evaluate(analyzer.analyze(TestSeries.trend("NEW", 60, 50, 0.2, 1_000_000)));

        assertThat(t.status()).isEqualTo(TradeSetup.Status.REJECTED);
        assertThat(t.notes()).anyMatch(n -> n.toLowerCase().contains("insufficient"));
    }

    @Test
    void horizonsScaleVolatilityBandBySquareRootOfSessions() {
        PriceSeries base = TestSeries.flat("BRK", 260, 1_000_000);
        PriceSeries full = TestSeries.append(base, 100.6, 104.5, 100.5, 104, 3_000_000);
        TechnicalSnapshot snap = analyzer.analyze(full);
        TradeSetup t = evaluator.evaluate(snap);

        assertThat(t.horizons()).hasSize(3)
                .extracting(TradeSetup.HorizonOutlook::sessions)
                .containsExactly(5, 21, 63);

        double atr = snap.atr14();
        TradeSetup.HorizonOutlook week = t.horizons().get(0);
        double band = atr * Math.sqrt(5);
        assertThat(week.upperBand()).isCloseTo(t.entry() + band, within(0.011));
        assertThat(week.lowerBand()).isCloseTo(t.entry() - band, within(0.011));
        assertThat(week.basis()).contains("ATR").contains("sqrt");
        // Bands widen with horizon
        assertThat(t.horizons().get(2).upperBand()).isGreaterThan(week.upperBand());
    }

    @Test
    void rejectedSetupHasNoHorizons() {
        TradeSetup t = breakoutTo(104, 1_000_000);

        assertThat(t.status()).isEqualTo(TradeSetup.Status.REJECTED);
        assertThat(t.horizons()).isEmpty();
    }

    @Test
    void downtrendIsRejected() {
        TradeSetup t = evaluator.evaluate(analyzer.analyze(TestSeries.trend("DN", 300, 100, -0.2, 1_000_000)));

        assertThat(t.status()).isEqualTo(TradeSetup.Status.REJECTED);
    }
}
