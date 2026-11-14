package com.lhakpa.stock_analyzer11102026.analysis.market;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.testsupport.TestSeries;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MarketRegimeAnalyzerTest {

    private final MarketRegimeAnalyzer analyzer = new MarketRegimeAnalyzer(new ScoringProperties());

    private static PriceSeries up(String s) {
        return TestSeries.trend(s, 300, 400, 0.1, 50_000_000);
    }

    private static PriceSeries down(String s) {
        return TestSeries.trend(s, 300, 400, -0.15, 50_000_000);
    }

    @Test
    void bothIndexesInHealthyUptrendIsFavorable() {
        MarketRegimeResult r = analyzer.analyze(List.of(up("SPY"), up("QQQ")));
        assertThat(r.regime()).isEqualTo(MarketRegime.FAVORABLE);
        assertThat(r.indexes()).allMatch(i -> i.healthPoints() == 4);
    }

    @Test
    void indexInDowntrendMakesRegimeUnfavorable() {
        MarketRegimeResult r = analyzer.analyze(List.of(up("SPY"), down("QQQ")));
        assertThat(r.regime()).isEqualTo(MarketRegime.UNFAVORABLE);
        assertThat(r.evidence()).anyMatch(e -> e.contains("QQQ"));
    }

    @Test
    void clusterOfDistributionDaysTurnsFavorableIntoUnfavorable() {
        PriceSeries spy = up("SPY");
        assertThat(analyzer.analyze(List.of(spy, up("QQQ"))).regime()).isEqualTo(MarketRegime.FAVORABLE);

        PriceSeries distributed = TestSeries.appendDistribution(spy, 6, 0.5);
        MarketRegimeResult r = analyzer.analyze(List.of(distributed, up("QQQ")));

        assertThat(r.regime()).isEqualTo(MarketRegime.UNFAVORABLE);
        assertThat(r.indexes().get(0).distributionDays25()).isGreaterThanOrEqualTo(6);
    }

    @Test
    void sidewaysIndexMakesRegimeUncertain() {
        MarketRegimeResult r = analyzer.analyze(List.of(up("SPY"), TestSeries.flat("QQQ", 300, 50_000_000)));
        assertThat(r.regime()).isEqualTo(MarketRegime.UNCERTAIN);
    }

    @Test
    void insufficientBenchmarkHistoryIsUnknownNotFavorable() {
        MarketRegimeResult r = analyzer.analyze(List.of(TestSeries.trend("SPY", 50, 400, 0.1, 1), up("QQQ")));
        assertThat(r.regime()).isEqualTo(MarketRegime.UNKNOWN);
        assertThat(r.missing()).isNotEmpty();
    }

    @Test
    void breadthIsReportedAsMissing() {
        MarketRegimeResult r = analyzer.analyze(List.of(up("SPY"), up("QQQ")));
        assertThat(r.missing()).anyMatch(m -> m.toLowerCase().contains("breadth"));
    }
}
