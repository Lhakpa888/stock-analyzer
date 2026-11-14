package com.lhakpa.stock_analyzer11102026.analysis.technical;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.testsupport.TestSeries;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TechnicalSetupScorerTest {

    private final ScoringProperties props = new ScoringProperties();
    private final TechnicalAnalyzer analyzer = new TechnicalAnalyzer(props);
    private final TechnicalSetupScorer scorer = new TechnicalSetupScorer(props);

    @Test
    void strongUptrendWithConfirmedBreakoutScoresHigh() {
        PriceSeries up = TestSeries.trend("UP", 300, 50, 0.15, 1_000_000);
        double c = up.last().close();
        PriceSeries s = TestSeries.append(up, c, c * 1.02, c * 0.999, c * 1.015, 2_000_000);

        ComponentScore score = scorer.score(analyzer.analyze(s));

        assertThat(score.points()).isGreaterThanOrEqualTo(70);
        assertThat(score.maxPoints()).isEqualTo(100);
    }

    @Test
    void downtrendScoresLow() {
        ComponentScore score = scorer.score(analyzer.analyze(TestSeries.trend("DN", 300, 100, -0.2, 1_000_000)));

        assertThat(score.points()).isLessThan(30);
        assertThat(score.status()).isEqualTo(ComponentScore.Status.FAIL);
    }

    @Test
    void insufficientDataScoresZeroAndIsNotTreatedAsPassing() {
        ComponentScore score = scorer.score(analyzer.analyze(TestSeries.trend("NEW", 60, 50, 0.2, 1_000_000)));

        assertThat(score.points()).isZero();
        assertThat(score.status()).isEqualTo(ComponentScore.Status.INSUFFICIENT_DATA);
        assertThat(score.missing()).isNotEmpty();
    }

    @Test
    void scoreNeverExceedsBounds() {
        PriceSeries up = TestSeries.trend("UP", 400, 20, 0.3, 5_000_000);
        ComponentScore score = scorer.score(analyzer.analyze(up));
        assertThat(score.points()).isBetween(0.0, 100.0);
    }
}
