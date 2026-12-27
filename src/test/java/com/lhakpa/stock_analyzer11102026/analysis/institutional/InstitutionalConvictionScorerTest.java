package com.lhakpa.stock_analyzer11102026.analysis.institutional;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary.Change;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InstitutionalConvictionScorerTest {

    static final LocalDate AS_OF = LocalDate.of(2026, 11, 10);
    final InstitutionalConvictionScorer scorer = new InstitutionalConvictionScorer(new ScoringProperties());

    static HoldingsSummary holdings(double weight, Change... changes) {
        List<HoldingsSummary.Position> ps = new ArrayList<>();
        for (int i = 0; i < changes.length; i++) {
            ps.add(new HoldingsSummary.Position("Mgr " + i, "c" + i, 1000, null, weight, changes[i], AS_OF.minusDays(5)));
        }
        return new HoldingsSummary("T", AS_OF.minusDays(50), AS_OF.minusDays(5), ps, null);
    }

    @Test
    void broadIncreasingOwnershipScoresHigh() {
        ComponentScore s = scorer.score(holdings(4.0, Change.NEW, Change.NEW, Change.INCREASED, Change.INCREASED,
                Change.UNCHANGED), AS_OF);
        assertThat(s.points()).isGreaterThanOrEqualTo(80);
        assertThat(s.maxPoints()).isEqualTo(100);
    }

    @Test
    void decliningOwnershipScoresLow() {
        ComponentScore s = scorer.score(holdings(1.0, Change.SOLD_OUT, Change.SOLD_OUT, Change.REDUCED), AS_OF);
        assertThat(s.points()).isLessThan(30);
    }

    @Test
    void missingHoldingsScoresZeroAsInsufficient() {
        ComponentScore s = scorer.score(null, AS_OF);
        assertThat(s.points()).isZero();
        assertThat(s.status()).isEqualTo(ComponentScore.Status.INSUFFICIENT_DATA);
    }

    @Test
    void concentrationAloneCannotProduceHighScore() {
        ComponentScore s = scorer.score(holdings(25.0, Change.UNCHANGED), AS_OF);
        assertThat(s.points()).isLessThan(50);
        assertThat(s.warnings()).anyMatch(w -> w.contains("does not imply"));
    }

    @Test
    void loadedDataWithNoTrackedHoldersScoresZeroWithAReasonNotInsufficient() {
        HoldingsSummary none = new HoldingsSummary("T", AS_OF.minusDays(50), AS_OF.minusDays(5), List.of(), null);
        ComponentScore s = scorer.score(none, AS_OF);
        assertThat(s.points()).isZero();
        assertThat(s.status()).isNotEqualTo(ComponentScore.Status.INSUFFICIENT_DATA);
        assertThat(s.evidence()).anyMatch(e -> e.contains("No tracked manager"));
    }

    @Test
    void holdingsFiledAfterTheAnalysisDateAreNotVisible() {
        HoldingsSummary future = new HoldingsSummary("T", AS_OF.minusDays(10), AS_OF.plusDays(3), List.of(), null);
        assertThat(scorer.score(future, AS_OF).status()).isEqualTo(ComponentScore.Status.INSUFFICIENT_DATA);
    }
}
