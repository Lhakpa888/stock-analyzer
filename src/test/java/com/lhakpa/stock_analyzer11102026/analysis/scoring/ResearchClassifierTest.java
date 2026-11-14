package com.lhakpa.stock_analyzer11102026.analysis.scoring;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore.Status;
import com.lhakpa.stock_analyzer11102026.analysis.technical.SetupPattern;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TradeSetup;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ResearchClassifierTest {

    final ScoringProperties props = new ScoringProperties();
    final ResearchClassifier classifier = new ResearchClassifier(props);

    static ComponentScore comp(String key, Status status) {
        return new ComponentScore(key, key, 10, 10, status, List.of(), List.of(), List.of(), 1, 1);
    }

    static final List<ComponentScore> HEALTHY = List.of(comp("C", Status.PASS), comp("A", Status.PASS),
            comp("L", Status.PASS));

    static TradeSetup setup(TradeSetup.Status status, boolean extended) {
        return new TradeSetup(status, SetupPattern.BREAKOUT_CONFIRMED, 100.0, 100.0, "", 92.0, "", 8.0, 8.0, 0.0,
                extended, List.of(), List.of(), List.of());
    }

    ClassificationResult classify(double canSlim, double tech, MarketRegime regime, List<ComponentScore> comps,
                                  TradeSetup setup, double completeness) {
        return classifier.classify(new ClassificationInput(canSlim, tech, regime, comps, setup, completeness));
    }

    @Test
    void strongEvidenceAcrossTheBoardIsStrongBuyCandidate() {
        ClassificationResult r = classify(80, 75, MarketRegime.FAVORABLE, HEALTHY, setup(TradeSetup.Status.VALID, false), 85);
        assertThat(r.classification()).isEqualTo(Classification.STRONG_BUY_CANDIDATE);
    }

    @Test
    void thresholdsAreInclusiveAtBoundary() {
        ClassificationResult r = classify(75, 70, MarketRegime.FAVORABLE, HEALTHY, setup(TradeSetup.Status.VALID, false), 70);
        assertThat(r.classification()).isEqualTo(Classification.STRONG_BUY_CANDIDATE);
        ClassificationResult below = classify(74.99, 70, MarketRegime.FAVORABLE, HEALTHY,
                setup(TradeSetup.Status.VALID, false), 70);
        assertThat(below.classification()).isEqualTo(Classification.WATCHLIST);
    }

    @Test
    void unfavorableMarketCapsAtWatchlistWithRiskFlag() {
        ClassificationResult r = classify(90, 90, MarketRegime.UNFAVORABLE, HEALTHY,
                setup(TradeSetup.Status.VALID, false), 90);
        assertThat(r.classification()).isEqualTo(Classification.WATCHLIST);
        assertThat(r.riskFlags()).anyMatch(f -> f.toLowerCase().contains("market"));
    }

    @Test
    void extendedOrPendingSetupDowngradesToWatchlist() {
        assertThat(classify(90, 90, MarketRegime.FAVORABLE, HEALTHY, setup(TradeSetup.Status.VALID, true), 90)
                .classification()).isEqualTo(Classification.WATCHLIST);
        assertThat(classify(90, 90, MarketRegime.FAVORABLE, HEALTHY, setup(TradeSetup.Status.PENDING_TRIGGER, false), 90)
                .classification()).isEqualTo(Classification.WATCHLIST);
    }

    @Test
    void failedCurrentEarningsBlocksStrongClassification() {
        List<ComponentScore> comps = List.of(comp("C", Status.FAIL), comp("A", Status.PASS), comp("L", Status.PASS));
        ClassificationResult r = classify(80, 80, MarketRegime.FAVORABLE, comps, setup(TradeSetup.Status.VALID, false), 90);
        assertThat(r.classification()).isEqualTo(Classification.WATCHLIST);
    }

    @Test
    void lowCompletenessIsInsufficientDataRegardlessOfScore() {
        ClassificationResult r = classify(90, 90, MarketRegime.FAVORABLE, HEALTHY, setup(TradeSetup.Status.VALID, false), 40);
        assertThat(r.classification()).isEqualTo(Classification.INSUFFICIENT_DATA);
    }

    @Test
    void weakScoreIsAvoid() {
        ClassificationResult r = classify(40, 80, MarketRegime.FAVORABLE, HEALTHY, setup(TradeSetup.Status.VALID, false), 90);
        assertThat(r.classification()).isEqualTo(Classification.AVOID);
        assertThat(r.reasons()).isNotEmpty();
    }
}
