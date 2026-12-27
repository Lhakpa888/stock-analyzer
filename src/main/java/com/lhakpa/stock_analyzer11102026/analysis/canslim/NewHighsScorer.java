package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;

import static java.lang.String.format;

/**
 * N — new products, management, highs. Reference scale: price-based 5, verified catalyst 5.
 * Qualitative catalysts are never inferred; without a catalyst provider they are reported as missing.
 */
public class NewHighsScorer implements CanSlimComponent {

    private final ScoringProperties props;

    public NewHighsScorer(ScoringProperties props) {
        this.props = props;
    }

    @Override
    public ComponentScore score(CanSlimInput in) {
        ScoreBuilder b = new ScoreBuilder("N", "New Highs / Catalysts", 10, props.getWeights().getN());
        TechnicalSnapshot t = in.stock();
        if (t.high52w() == null) {
            b.missing("52-week high (requires one year of price history)");
        } else {
            b.available();
            double below = t.pctBelowHigh52w();
            String ev = format("Close %.2f is %.1f%% below 52-week high %.2f", t.lastClose(), below, t.high52w());
            if (Boolean.TRUE.equals(t.newHigh52w()) || below <= props.getNearHighPct()) {
                b.award(5, (Boolean.TRUE.equals(t.newHigh52w()) ? "New 52-week high. " : "") + ev);
            } else if (below <= props.getWithinHighPct()) {
                b.award(3, ev);
            } else {
                b.warn(ev);
            }
        }
        b.noSource("Verified catalyst (new product, management change, or other news) — no catalyst data provider configured");
        return b.build();
    }
}
