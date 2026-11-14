package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.analysis.canslim.CanSlimResult;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.Classification;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ClassificationResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TradeSetup;

import java.util.ArrayList;
import java.util.List;

import static java.lang.String.format;

/**
 * Builds the "why did this qualify, and what would invalidate it?" narrative strictly from computed results.
 * No external facts, forecasts or price targets are introduced.
 */
public class ExplanationGenerator {

    private final ScoringProperties props;

    public ExplanationGenerator(ScoringProperties props) {
        this.props = props;
    }

    public AnalysisReport.Explanation generate(String ticker, ClassificationResult cls, CanSlimResult canSlim,
                                               ComponentScore tech, ComponentScore inst, TechnicalSnapshot t,
                                               TradeSetup setup, MarketRegimeResult market, List<String> missing) {
        String summary = format("%s is classified %s: CAN SLIM %.1f/100, Technical Setup %.1f/100, Institutional "
                        + "Conviction %.1f/100, market regime %s, data completeness %.0f%%.",
                ticker, cls.classification().name().replace('_', ' '), canSlim.total(), tech.points(), inst.points(),
                market.regime(), canSlim.completenessPct());

        List<String> why = new ArrayList<>();
        if (cls.classification() == Classification.STRONG_BUY_CANDIDATE || cls.classification() == Classification.WATCHLIST) {
            for (ComponentScore c : canSlim.components()) {
                if (c.status() == ComponentScore.Status.PASS && !c.evidence().isEmpty()) {
                    why.add(c.key() + " — " + c.evidence().get(0));
                }
            }
            if (setup.status() != TradeSetup.Status.REJECTED && setup.entryRationale() != null) {
                why.add("Setup — " + setup.entryRationale());
            }
        }
        cls.reasons().forEach(r -> why.add("Classification rule — " + r));

        List<String> invalidates = new ArrayList<>();
        if (setup.stop() != null) {
            invalidates.add(format("A close below the hypothetical stop %.2f (%s)", setup.stop(), setup.stopRationale()));
        }
        if (t.smaMid() != null) {
            invalidates.add(format("A close below the %d-bar moving average (%.2f) on above-average volume",
                    t.timeframe().maMid(), t.smaMid()));
        }
        invalidates.add(format("Market regime turning UNFAVORABLE (index below 200-day SMA with 50-day below 200-day, "
                + "or ≥%d distribution days in 25 sessions)", props.getDistributionDaysUnfavorable()));
        invalidates.add(format("Next reported quarterly EPS growth below %.0f%% year over year, or decelerating",
                props.getQuarterlyEpsGrowthPct()));
        invalidates.add("Reductions or sell-outs by tracked managers in subsequent 13F filings");
        if (cls.classification() == Classification.AVOID || cls.classification() == Classification.INSUFFICIENT_DATA) {
            invalidates.add(0, "Thesis not established; see failed criteria and missing evidence");
        }
        return new AnalysisReport.Explanation(summary, why, invalidates, missing);
    }
}
