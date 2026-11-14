package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;

import java.util.List;

public class CanSlimScorer {

    private final List<CanSlimComponent> components;
    private final ScoringProperties props;

    public CanSlimScorer(List<CanSlimComponent> components, ScoringProperties props) {
        this.components = List.copyOf(components);
        this.props = props;
    }

    public static CanSlimScorer withDefaults(ScoringProperties p) {
        return new CanSlimScorer(List.of(new CurrentEarningsScorer(p), new AnnualEarningsScorer(p), new NewHighsScorer(p),
                new SupplyDemandScorer(p), new LeadershipScorer(p), new InstitutionalSponsorshipScorer(p),
                new MarketDirectionScorer(p)), p);
    }

    public CanSlimResult score(CanSlimInput input) {
        List<ComponentScore> scores = components.stream().map(c -> c.score(input)).toList();
        double sum = scores.stream().mapToDouble(ComponentScore::points).sum();
        double totalWeight = props.getWeights().total();
        double total = totalWeight <= 0 ? 0 : sum * 100.0 / totalWeight;
        int expected = scores.stream().mapToInt(ComponentScore::metricsExpected).sum();
        int available = scores.stream().mapToInt(ComponentScore::metricsAvailable).sum();
        double completeness = expected == 0 ? 0 : available * 100.0 / expected;
        return new CanSlimResult(ScoreBuilder.round2(Math.min(100, total)), scores, ScoreBuilder.round2(completeness));
    }
}
