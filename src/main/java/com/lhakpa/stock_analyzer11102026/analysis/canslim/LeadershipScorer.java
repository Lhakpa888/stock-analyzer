package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;

import static java.lang.String.format;

/**
 * L — leader or laggard. Reference scale: weighted RS proxy excess 9, 3/6/12-month outperformance 2 each.
 * The RS proxy is calculated by this application and is not the proprietary IBD Relative Strength Rating.
 */
public class LeadershipScorer implements CanSlimComponent {

    private final ScoringProperties props;

    public LeadershipScorer(ScoringProperties props) {
        this.props = props;
    }

    @Override
    public ComponentScore score(CanSlimInput in) {
        ScoreBuilder b = new ScoreBuilder("L", "Leader or Laggard", 15, props.getWeights().getL());
        TechnicalSnapshot s = in.stock();
        TechnicalSnapshot m = in.benchmark();
        if (m == null) {
            b.missing("Benchmark (S&P 500 proxy) price history");
            b.noSource("Industry peer comparison (no peer universe configured)");
            return b.build();
        }
        if (s.weightedPerformancePct() == null || m.weightedPerformancePct() == null) {
            b.missing("Weighted relative-strength proxy (needs 12 months of stock and benchmark history)");
        } else {
            b.available();
            double excess = s.weightedPerformancePct() - m.weightedPerformancePct();
            String ev = format("Weighted RS proxy (calculated, not IBD RS Rating): stock %.1f vs %s %.1f, excess %+.1f pp",
                    s.weightedPerformancePct(), m.symbol(), m.weightedPerformancePct(), excess);
            if (excess >= props.getRsExcessStrongPp()) {
                b.award(9, ev);
            } else if (excess >= props.getRsExcessModeratePp()) {
                b.award(6, ev);
            } else if (excess > 0) {
                b.award(3, ev);
            } else {
                b.warn(ev);
            }
        }
        compare(b, "3-month", s.perf3mPct(), m.perf3mPct(), m.symbol());
        compare(b, "6-month", s.perf6mPct(), m.perf6mPct(), m.symbol());
        compare(b, "12-month", s.perf12mPct(), m.perf12mPct(), m.symbol());
        b.noSource("Industry peer comparison (no peer universe configured)");
        return b.build();
    }

    private static void compare(ScoreBuilder b, String label, Double stock, Double bench, String sym) {
        if (stock == null || bench == null) {
            b.missing(label + " performance vs benchmark");
            return;
        }
        b.available();
        String ev = format("%s return %+.1f%% vs %s %+.1f%%", label, stock, sym, bench);
        if (stock > bench) {
            b.award(2, ev);
        } else {
            b.warn(ev + " (underperformed)");
        }
    }
}
