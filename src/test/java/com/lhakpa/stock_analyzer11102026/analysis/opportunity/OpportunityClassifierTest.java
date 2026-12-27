package com.lhakpa.stock_analyzer11102026.analysis.opportunity;

import com.lhakpa.stock_analyzer11102026.analysis.canslim.CanSlimResult;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ClassificationResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.SetupPattern;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TradeSetup;
import com.lhakpa.stock_analyzer11102026.application.AnalysisReport;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OpportunityClassifierTest {

    final ScoringProperties props = new ScoringProperties();
    final OpportunityClassifier classifier = new OpportunityClassifier(props);

    ComponentScore cs(String key, ComponentScore.Status status) {
        return new ComponentScore(key, key + " name", 10, 10, status, List.of(), List.of(), List.of(), 1, 1);
    }

    AnalysisReport report(double canSlim, double tech, double completeness, TradeSetup setup,
                          MarketRegime regime, ComponentScore.Status techStatus) {
        List<ComponentScore> components = List.of(cs("C", ComponentScore.Status.PASS), cs("A", ComponentScore.Status.PASS),
                cs("N", ComponentScore.Status.PASS), cs("S", ComponentScore.Status.PASS), cs("L", ComponentScore.Status.PASS),
                cs("I", ComponentScore.Status.PASS), cs("M", ComponentScore.Status.PASS));
        CanSlimResult can = new CanSlimResult(canSlim, components, completeness);
        ComponentScore techScore = new ComponentScore("T", "Technical", tech, 100, techStatus, List.of(), List.of(),
                List.of(), 5, 5);
        ComponentScore inst = new ComponentScore("I", "Inst", 50, 100, ComponentScore.Status.PASS, List.of(), List.of(),
                List.of(), 4, 4);
        TechnicalSnapshot snap = new TechnicalSnapshot("X", Timeframe.DAILY, 300, LocalDate.now(), setup.currentPrice(),
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, List.of());
        return new AnalysisReport("X", "X Co", Timeframe.DAILY, LocalDate.now(), null, "v", "DEMO", true,
                new ClassificationResult(null, List.of(), List.of()), can, techScore, inst, null, completeness, snap,
                setup,
                new MarketRegimeResult(regime, LocalDate.now(), List.of(), List.of(), List.of()),
                (com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBias) null,
                (HoldingsSummary) null, List.of(), List.of(), List.of(), List.of(), List.of(), null, "d", List.of(), null);
    }

    TradeSetup validSetup() {
        return new TradeSetup(TradeSetup.Status.VALID, SetupPattern.BREAKOUT_CONFIRMED, 30.0, 30.0, "r", 28.0, "s",
                2.0, 6.7, 0.0, false, List.of(), List.of(), List.of());
    }

    @Test
    void readyForReviewWhenAllConfirmationsMet() {
        var a = classifier.classify(report(80, 70, 95, validSetup(), MarketRegime.FAVORABLE,
                ComponentScore.Status.PASS));
        assertThat(a).isPresent();
        assertThat(a.get().state()).isEqualTo(OpportunityState.READY_FOR_REVIEW);
    }

    @Test
    void approachingEntryWhenTriggerPending() {
        TradeSetup pending = new TradeSetup(TradeSetup.Status.PENDING_TRIGGER, SetupPattern.NEAR_PIVOT, 30.0, 31.0,
                "r", 28.0, "s", 2.0, 6.7, -3.2, false, List.of(), List.of(), List.of());
        var a = classifier.classify(report(65, 50, 90, pending, MarketRegime.UNCERTAIN,
                ComponentScore.Status.PASS));
        assertThat(a).isPresent();
        assertThat(a.get().state()).isEqualTo(OpportunityState.APPROACHING_ENTRY);
    }

    @Test
    void watchlistFloor() {
        TradeSetup none = TradeSetup.rejected(SetupPattern.NONE, 30.0, List.of("no setup"));
        // rejected → INVALIDATED; use PENDING with NONE pattern instead
        TradeSetup pendingNone = new TradeSetup(TradeSetup.Status.PENDING_TRIGGER, SetupPattern.NONE, 30.0, null,
                null, null, null, null, null, null, false, List.of(), List.of(), List.of());
        var a = classifier.classify(report(65, 50, 90, pendingNone, MarketRegime.FAVORABLE,
                ComponentScore.Status.PASS));
        assertThat(a).isPresent();
        assertThat(a.get().state()).isEqualTo(OpportunityState.WATCHLIST);
    }

    @Test
    void belowWatchlistFloorIsNotACandidate() {
        TradeSetup pendingNone = new TradeSetup(TradeSetup.Status.PENDING_TRIGGER, SetupPattern.NONE, 30.0, null,
                null, null, null, null, null, null, false, List.of(), List.of(), List.of());
        assertThat(classifier.classify(report(40, 50, 90, pendingNone, MarketRegime.FAVORABLE,
                ComponentScore.Status.PASS))).isEmpty();
    }

    @Test
    void invalidatedWhenSetupRejected() {
        TradeSetup rejected = TradeSetup.rejected(SetupPattern.NONE, 30.0, List.of("downtrend"));
        var a = classifier.classify(report(80, 70, 95, rejected, MarketRegime.FAVORABLE,
                ComponentScore.Status.PASS));
        assertThat(a).isPresent();
        assertThat(a.get().state()).isEqualTo(OpportunityState.INVALIDATED);
        assertThat(a.get().reasons()).contains("downtrend");
    }

    @Test
    void invalidatedWhenCloseBelowStop() {
        TradeSetup s = new TradeSetup(TradeSetup.Status.VALID, SetupPattern.PULLBACK_TO_SUPPORT, 27.0, 28.0, "r",
                28.5, "s", 0.5, 10.0, -3.6, false, List.of(), List.of(), List.of());
        var a = classifier.classify(report(80, 70, 95, s, MarketRegime.FAVORABLE, ComponentScore.Status.PASS));
        assertThat(a).isPresent();
        assertThat(a.get().state()).isEqualTo(OpportunityState.INVALIDATED);
    }

    @Test
    void insufficientDataWhenCompletenessLow() {
        var a = classifier.classify(report(80, 70, 40, validSetup(), MarketRegime.FAVORABLE,
                ComponentScore.Status.PASS));
        assertThat(a).isPresent();
        assertThat(a.get().state()).isEqualTo(OpportunityState.INSUFFICIENT_DATA);
    }

    @Test
    void unfavorableRegimeBlocksReadyButAllowsWatchlist() {
        TradeSetup pendingNone = new TradeSetup(TradeSetup.Status.PENDING_TRIGGER, SetupPattern.NONE, 30.0, null,
                null, null, null, null, null, null, false, List.of(), List.of(), List.of());
        var a = classifier.classify(report(80, 70, 95, pendingNone, MarketRegime.UNFAVORABLE,
                ComponentScore.Status.PASS));
        assertThat(a).isPresent();
        assertThat(a.get().state()).isEqualTo(OpportunityState.WATCHLIST);
    }
}
