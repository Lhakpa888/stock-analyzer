package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;

import static java.lang.String.format;

/** S — supply and demand. Reference scale: up/down volume 5, liquidity 3, accumulation vs distribution 2. */
public class SupplyDemandScorer implements CanSlimComponent {

    private final ScoringProperties props;

    public SupplyDemandScorer(ScoringProperties props) {
        this.props = props;
    }

    @Override
    public ComponentScore score(CanSlimInput in) {
        ScoreBuilder b = new ScoreBuilder("S", "Supply and Demand", 10, props.getWeights().getS());
        TechnicalSnapshot t = in.stock();
        if (t.upDownVolumeRatio50() == null) {
            b.missing("Up/down volume ratio (needs " + (t.timeframe().maMid() + 1) + " bars)");
        } else {
            b.available();
            double r = t.upDownVolumeRatio50();
            String ev = format("Up/down volume ratio %.2f over last %d bars", r, t.timeframe().maMid());
            if (r >= props.getUpDownVolumeRatio()) {
                b.award(5, ev + " indicates accumulation");
            } else if (r >= 1.0) {
                b.award(3, ev);
            } else {
                b.warn(ev + " indicates distribution");
            }
        }
        if (t.avgDollarVolume50() == null) {
            b.missing("Average dollar volume");
        } else {
            b.available();
            double dv = t.avgDollarVolume50();
            String ev = format("Average daily dollar volume $%,.0f (avg volume %,.0f)", dv, t.avgVolume50());
            if (dv >= props.getMinDollarVolume()) {
                b.award(3, ev);
            } else if (dv >= props.getLowDollarVolume()) {
                b.award(1, ev + " (limited liquidity)");
            } else {
                b.warn(ev + " is illiquid");
            }
        }
        if (t.accumulationDays25() == null || t.distributionDays25() == null) {
            b.missing("Accumulation/distribution day counts");
        } else {
            b.available();
            String ev = format("%d accumulation vs %d distribution days (recent window)",
                    t.accumulationDays25(), t.distributionDays25());
            if (t.accumulationDays25() > t.distributionDays25()) {
                b.award(2, ev);
            } else {
                b.warn(ev);
            }
        }
        if (t.relativeVolume() != null && t.relativeVolume() >= 2.0) {
            b.warn(format("Unusual volume on last bar: %.2fx average", t.relativeVolume()));
        }
        in.fundamentals().asOf(in.asOf()).latestInstant(Metric.SHARES_OUTSTANDING).ifPresentOrElse(
                s -> b.award(0, format("Shares outstanding %,.0f as of %s (informational)", s.value(), s.periodEnd())),
                () -> b.warn("Shares outstanding unavailable"));
        b.noSource("Float (not available from configured providers)");
        return b.build();
    }
}
