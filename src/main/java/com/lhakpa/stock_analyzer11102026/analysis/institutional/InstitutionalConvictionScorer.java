package com.lhakpa.stock_analyzer11102026.analysis.institutional;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary.Change;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

import static java.lang.String.format;

/**
 * Institutional Conviction Score (0–100), separate from CAN SLIM.
 * Breadth 40 (holders / 5), net change direction 35, new positions 15, average portfolio weight 10.
 */
public class InstitutionalConvictionScorer {

    private static final int BREADTH_TARGET = 5;
    private final ScoringProperties props;

    public InstitutionalConvictionScorer(ScoringProperties props) {
        this.props = props;
    }

    public ComponentScore score(HoldingsSummary holdings, LocalDate asOf) {
        ScoreBuilder b = new ScoreBuilder("INST", "Institutional Conviction", 100, 100);
        HoldingsSummary h = holdings == null ? null : holdings.visibleAsOf(asOf);
        if (h == null) {
            b.missing("Tracked-manager 13F holdings");
            return b.build();
        }
        b.available();
        if (h.positions().isEmpty()) {
            b.award(0, format("No tracked manager reports a position (quarter ending %s, latest filing %s)",
                    h.periodOfReport(), h.latestFilingDate()));
            return b.build();
        }
        long holders = h.currentHolders();
        b.award(40.0 * Math.min(holders, BREADTH_TARGET) / BREADTH_TARGET,
                format("Breadth: %d of %d tracked managers currently hold", holders, BREADTH_TARGET));

        long total = h.positions().size();
        long net = h.count(Change.NEW) + h.count(Change.INCREASED) - h.count(Change.REDUCED) - h.count(Change.SOLD_OUT);
        double netRatio = (double) net / total;
        if (netRatio > 0) {
            b.award(35 * netRatio, format("Net change ratio %+.2f (more managers added than reduced)", netRatio));
        } else {
            b.warn(format("Net change ratio %+.2f (reductions outweigh additions)", netRatio));
        }

        long newPositions = h.count(Change.NEW);
        if (newPositions > 0) {
            b.award(15.0 * Math.min(newPositions, 2) / 2, newPositions + " newly reported position(s)");
        }

        Double avgWeight = h.averageWeightPct();
        if (avgWeight == null) {
            b.missing("Portfolio weight of holders");
        } else {
            b.available();
            if (avgWeight >= 3) {
                b.award(10, format("Average portfolio weight %.1f%% among holders", avgWeight));
            } else if (avgWeight >= 1) {
                b.award(5, format("Average portfolio weight %.1f%% among holders", avgWeight));
            }
            b.warn("A larger portfolio weight does not imply greater future upside");
        }
        long age = ChronoUnit.DAYS.between(h.latestFilingDate(), asOf);
        if (age > props.getFilingStaleDays()) {
            b.warn(format("Holdings data is stale: latest filing is %d days old", age));
        }
        return b.build();
    }
}
