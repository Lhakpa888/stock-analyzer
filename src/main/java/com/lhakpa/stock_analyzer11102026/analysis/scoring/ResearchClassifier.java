package com.lhakpa.stock_analyzer11102026.analysis.scoring;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TradeSetup;

import java.util.ArrayList;
import java.util.List;

import static java.lang.String.format;

/** Deterministic, rule-based research classification. Rules are documented in docs/ARCHITECTURE.md. */
public class ResearchClassifier {

    private final ScoringProperties props;

    public ResearchClassifier(ScoringProperties props) {
        this.props = props;
    }

    public ClassificationResult classify(ClassificationInput in) {
        List<String> reasons = new ArrayList<>();
        List<String> risks = new ArrayList<>();

        if (in.completenessPct() < props.getMinCompletenessPct()) {
            reasons.add(format("Data completeness %.0f%% is below the %.0f%% minimum required to classify",
                    in.completenessPct(), props.getMinCompletenessPct()));
            return new ClassificationResult(Classification.INSUFFICIENT_DATA, reasons, risks);
        }

        if (in.regime() == MarketRegime.UNFAVORABLE) {
            risks.add("Market regime is UNFAVORABLE: most stocks follow the general market; elevated risk");
        } else if (in.regime() == MarketRegime.UNKNOWN) {
            risks.add("Market regime could not be determined");
        }
        TradeSetup setup = in.setup();
        if (setup != null && setup.extended()) {
            risks.add("Price is extended beyond the hypothetical entry; chasing increases risk");
        }

        List<String> blockers = new ArrayList<>();
        if (in.canSlimScore() < props.getStrongCanSlim()) {
            blockers.add(format("CAN SLIM score %.1f < %.0f", in.canSlimScore(), props.getStrongCanSlim()));
        }
        if (in.technicalScore() < props.getStrongTechnical()) {
            blockers.add(format("Technical score %.1f < %.0f", in.technicalScore(), props.getStrongTechnical()));
        }
        if (in.regime() == MarketRegime.UNFAVORABLE || in.regime() == MarketRegime.UNKNOWN) {
            blockers.add("Market regime is " + in.regime());
        }
        for (ComponentScore c : in.components()) {
            if ((c.key().equals("C") || c.key().equals("L"))
                    && (c.status() == ComponentScore.Status.FAIL || c.status() == ComponentScore.Status.INSUFFICIENT_DATA)) {
                blockers.add(c.name() + " is " + c.status());
            }
        }
        if (in.completenessPct() < props.getStrongCompletenessPct()) {
            blockers.add(format("Data completeness %.0f%% < %.0f%%", in.completenessPct(), props.getStrongCompletenessPct()));
        }
        if (setup == null || setup.status() != TradeSetup.Status.VALID) {
            blockers.add("No valid, triggered technical setup"
                    + (setup != null && !setup.notes().isEmpty() ? ": " + setup.notes().get(0) : ""));
        } else if (setup.extended()) {
            blockers.add("Setup is extended beyond the maximum chase distance");
        }

        if (blockers.isEmpty()) {
            reasons.add(format("CAN SLIM %.1f, Technical %.1f, regime %s, completeness %.0f%%, valid setup",
                    in.canSlimScore(), in.technicalScore(), in.regime(), in.completenessPct()));
            return new ClassificationResult(Classification.STRONG_BUY_CANDIDATE, reasons, risks);
        }
        if (in.canSlimScore() >= props.getWatchlistCanSlim()) {
            reasons.add(format("CAN SLIM %.1f ≥ %.0f watchlist threshold, but not all confirmations are present",
                    in.canSlimScore(), props.getWatchlistCanSlim()));
            reasons.addAll(blockers);
            return new ClassificationResult(Classification.WATCHLIST, reasons, risks);
        }
        reasons.add(format("CAN SLIM %.1f is below the %.0f watchlist threshold", in.canSlimScore(),
                props.getWatchlistCanSlim()));
        reasons.addAll(blockers);
        return new ClassificationResult(Classification.AVOID, reasons, risks);
    }
}
