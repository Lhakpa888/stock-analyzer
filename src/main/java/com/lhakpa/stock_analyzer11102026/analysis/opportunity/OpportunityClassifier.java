package com.lhakpa.stock_analyzer11102026.analysis.opportunity;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.SetupPattern;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TradeSetup;
import com.lhakpa.stock_analyzer11102026.application.AnalysisReport;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static java.lang.String.format;

/**
 * Maps a completed {@link AnalysisReport} to a radar state. Rules are evaluated in order; the first match wins.
 * <ol>
 *   <li>INSUFFICIENT_DATA — completeness below {@code minCompletenessPct}, or the technical score is
 *       INSUFFICIENT_DATA.</li>
 *   <li>INVALIDATED — the trade setup is REJECTED, the last close is below the hypothetical stop, or the C
 *       (current earnings) or L (leadership) CAN SLIM component FAILED.</li>
 *   <li>READY_FOR_REVIEW — setup VALID and not extended, CAN SLIM ≥ strong threshold, technical ≥ strong
 *       threshold, completeness ≥ strong threshold, regime FAVORABLE or UNCERTAIN.</li>
 *   <li>APPROACHING_ENTRY — CAN SLIM ≥ watchlist threshold, regime not UNFAVORABLE/UNKNOWN, and the pattern is
 *       NEAR_PIVOT, PULLBACK_TO_SUPPORT or BREAKOUT_UNCONFIRMED (trigger not yet confirmed).</li>
 *   <li>WATCHLIST — CAN SLIM ≥ watchlist threshold (floor).</li>
 *   <li>Otherwise empty: below the watchlist floor the stock is not a radar candidate.</li>
 * </ol>
 * States are computed only from persisted analysis outputs — no external or subjective inputs.
 */
public class OpportunityClassifier {

    private final ScoringProperties props;

    public OpportunityClassifier(ScoringProperties props) {
        this.props = props;
    }

    public Optional<OpportunityAssessment> classify(AnalysisReport r) {
        List<String> reasons = new ArrayList<>();
        double canSlim = r.canSlim().total();
        double tech = r.technicalScore().points();
        double completeness = r.canSlim().completenessPct();
        TradeSetup setup = r.tradeSetup();
        MarketRegime regime = r.marketRegime().regime();

        if (completeness < props.getMinCompletenessPct()
                || r.technicalScore().status() == ComponentScore.Status.INSUFFICIENT_DATA) {
            if (r.dataGap() != null) {
                reasons.add(r.dataGap().message());
            } else {
                reasons.add(format("Completeness %.0f%% < %.0f%% or technical data insufficient", completeness,
                        props.getMinCompletenessPct()));
            }
            return Optional.of(new OpportunityAssessment(OpportunityState.INSUFFICIENT_DATA, reasons));
        }

        if (setup.status() == TradeSetup.Status.REJECTED) {
            reasons.addAll(setup.notes().isEmpty() ? List.of("Technical setup rejected") : setup.notes());
            return Optional.of(new OpportunityAssessment(OpportunityState.INVALIDATED, reasons));
        }
        if (setup.stop() != null && r.technical().lastClose() != null && r.technical().lastClose() < setup.stop()) {
            reasons.add(format("Last close %.2f is below the invalidation stop %.2f", r.technical().lastClose(),
                    setup.stop()));
            return Optional.of(new OpportunityAssessment(OpportunityState.INVALIDATED, reasons));
        }
        for (ComponentScore c : r.canSlim().components()) {
            if ((c.key().equals("C") || c.key().equals("L")) && c.status() == ComponentScore.Status.FAIL) {
                reasons.add(c.name() + " failed: " + (c.warnings().isEmpty() ? "criteria not met" : c.warnings().get(0)));
                return Optional.of(new OpportunityAssessment(OpportunityState.INVALIDATED, reasons));
            }
        }

        boolean regimeOk = regime == MarketRegime.FAVORABLE || regime == MarketRegime.UNCERTAIN;
        if (setup.status() == TradeSetup.Status.VALID && !setup.extended()
                && canSlim >= props.getStrongCanSlim() && tech >= props.getStrongTechnical()
                && completeness >= props.getStrongCompletenessPct() && regimeOk) {
            reasons.add(format("CAN SLIM %.1f, technical %.1f, completeness %.0f%%, regime %s, confirmed setup",
                    canSlim, tech, completeness, regime));
            return Optional.of(new OpportunityAssessment(OpportunityState.READY_FOR_REVIEW, reasons));
        }

        SetupPattern p = setup.pattern();
        boolean triggerPending = p == SetupPattern.NEAR_PIVOT || p == SetupPattern.PULLBACK_TO_SUPPORT
                || p == SetupPattern.BREAKOUT_UNCONFIRMED;
        if (canSlim >= props.getWatchlistCanSlim() && regime != MarketRegime.UNFAVORABLE
                && regime != MarketRegime.UNKNOWN && triggerPending) {
            reasons.add(format("CAN SLIM %.1f ≥ %.0f with %s pattern; entry trigger not confirmed",
                    canSlim, props.getWatchlistCanSlim(), p));
            return Optional.of(new OpportunityAssessment(OpportunityState.APPROACHING_ENTRY, reasons));
        }

        if (canSlim >= props.getWatchlistCanSlim()) {
            reasons.add(format("CAN SLIM %.1f ≥ %.0f watchlist threshold; no confirmed entry setup",
                    canSlim, props.getWatchlistCanSlim()));
            return Optional.of(new OpportunityAssessment(OpportunityState.WATCHLIST, reasons));
        }
        return Optional.empty();
    }
}
