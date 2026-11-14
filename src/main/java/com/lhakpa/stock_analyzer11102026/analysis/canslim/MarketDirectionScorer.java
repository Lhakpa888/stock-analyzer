package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;

/** M — market direction. FAVORABLE 20, UNCERTAIN 10, UNFAVORABLE 0, UNKNOWN 0 (insufficient data). */
public class MarketDirectionScorer implements CanSlimComponent {

    private final ScoringProperties props;

    public MarketDirectionScorer(ScoringProperties props) {
        this.props = props;
    }

    @Override
    public ComponentScore score(CanSlimInput in) {
        ScoreBuilder b = new ScoreBuilder("M", "Market Direction", 20, props.getWeights().getM());
        MarketRegimeResult m = in.market();
        if (m == null) {
            b.missing("Market regime");
            return b.build();
        }
        String detail = String.join("; ", m.evidence());
        switch (m.regime()) {
            case FAVORABLE -> b.available().award(20, "Market regime FAVORABLE: " + detail);
            case UNCERTAIN -> b.available().award(10, "Market regime UNCERTAIN: " + detail);
            case UNFAVORABLE -> b.available().warn("Market regime UNFAVORABLE: " + detail);
            case UNKNOWN -> b.missing("Market regime (benchmark data insufficient)");
        }
        m.missing().forEach(b::warn);
        return b.build();
    }
}
