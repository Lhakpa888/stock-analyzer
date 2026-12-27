package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary.Change;

import java.time.temporal.ChronoUnit;

import static java.lang.String.format;

/**
 * I — institutional sponsorship from tracked-manager 13F holdings. Reference scale: breadth 4, net change 4, new 2.
 * Only filings published on or before the decision date are considered.
 */
public class InstitutionalSponsorshipScorer implements CanSlimComponent {

    private final ScoringProperties props;

    public InstitutionalSponsorshipScorer(ScoringProperties props) {
        this.props = props;
    }

    @Override
    public ComponentScore score(CanSlimInput in) {
        ScoreBuilder b = new ScoreBuilder("I", "Institutional Sponsorship", 10, props.getWeights().getI());
        HoldingsSummary h = in.holdings() == null ? null : in.holdings().visibleAsOf(in.asOf());
        if (h == null) {
            b.missing("Tracked-manager 13F holdings filed on or before " + in.asOf());
            return b.build();
        }
        b.available();
        long holders = h.currentHolders();
        long net = h.count(Change.NEW) + h.count(Change.INCREASED) - h.count(Change.REDUCED) - h.count(Change.SOLD_OUT);
        String period = format(" (quarter ending %s, latest filing %s)", h.periodOfReport(), h.latestFilingDate());
        if (holders >= props.getTrackedHoldersStrong()) {
            b.award(4, holders + " tracked managers report a position" + period);
        } else if (holders >= 1) {
            b.award(2, holders + " tracked manager(s) report a position" + period);
        } else {
            b.warn("No tracked managers report a current position" + period);
        }
        if (h.positions().isEmpty()) {
            b.warn("13F data reflects quarter-end holdings disclosed up to 45 days later");
            return b.build(); // no holders: nothing to score for changes (not "neutral")
        }
        String change = format("Reported holding changes: %d new, %d increased, %d reduced, %d sold out",
                h.count(Change.NEW), h.count(Change.INCREASED), h.count(Change.REDUCED), h.count(Change.SOLD_OUT));
        if (net > 0) {
            b.award(4, change + " (net accumulation)");
        } else if (net == 0) {
            b.award(2, change + " (neutral)");
        } else {
            b.warn(change + " (net reduction)");
        }
        if (h.count(Change.NEW) > 0) {
            b.award(2, h.count(Change.NEW) + " newly reported position(s)");
        }
        long age = ChronoUnit.DAYS.between(h.latestFilingDate(), in.asOf());
        if (age > props.getFilingStaleDays()) {
            b.warn(format("Holdings data is stale: latest filing is %d days old", age));
        }
        b.warn("13F data reflects quarter-end holdings disclosed up to 45 days later; changes are not executed trades");
        return b.build();
    }
}
