package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore.Status;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary.Change;
import com.lhakpa.stock_analyzer11102026.testsupport.TestFundamentals;
import com.lhakpa.stock_analyzer11102026.testsupport.TestSeries;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric.EPS_DILUTED;
import static com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric.NET_INCOME;
import static com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric.REVENUE;
import static com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric.SHARES_OUTSTANDING;
import static com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric.STOCKHOLDERS_EQUITY;
import static org.assertj.core.api.Assertions.assertThat;

class CanSlimComponentsTest {

    static final LocalDate AS_OF = LocalDate.of(2026, 11, 10);
    static final LocalDate LAST_Q = LocalDate.of(2026, 9, 30);
    static final LocalDate LAST_FY = LocalDate.of(2025, 12, 31);

    final ScoringProperties props = new ScoringProperties();
    final TechnicalAnalyzer ta = new TechnicalAnalyzer(props);

    static MarketRegimeResult regime(MarketRegime r) {
        return new MarketRegimeResult(r, AS_OF, List.of(), List.of("test regime " + r), List.of());
    }

    CanSlimInput input(FundamentalsSnapshot f) {
        TechnicalSnapshot stock = ta.analyze(TestSeries.trend("T", 300, 30, 0.15, 2_000_000));
        TechnicalSnapshot bench = ta.analyze(TestSeries.trend("SPY", 300, 400, 0.03, 50_000_000));
        return new CanSlimInput(f, stock, bench, null, regime(MarketRegime.FAVORABLE), AS_OF);
    }

    static FundamentalsSnapshot growthCompany() {
        return TestFundamentals.of("T")
                .quarterly(EPS_DILUTED, LAST_Q, 0.50, 0.55, 0.60, 0.62, 0.70, 0.80, 0.90, 1.00)
                .quarterly(REVENUE, LAST_Q, 100, 105, 110, 115, 125, 135, 145, 150)
                .annual(EPS_DILUTED, LAST_FY, 1.0, 1.3, 1.7, 2.2)
                .annual(NET_INCOME, LAST_FY, 100, 130, 170, 220)
                .instant(STOCKHOLDERS_EQUITY, LAST_FY, 880)
                .instant(SHARES_OUTSTANDING, LAST_Q, 100_000_000)
                .build();
    }

    @Nested
    class CurrentEarnings {
        final CurrentEarningsScorer c = new CurrentEarningsScorer(props);

        @Test
        void strongAcceleratingGrowthPasses() {
            ComponentScore s = c.score(input(growthCompany()));
            assertThat(s.status()).isEqualTo(Status.PASS);
            assertThat(s.points()).isEqualTo(20.0);
            assertThat(s.evidence()).anyMatch(e -> e.contains("61.3%"));
        }

        @Test
        void negativeEpsGrowthFails() {
            FundamentalsSnapshot f = TestFundamentals.of("T")
                    .quarterly(EPS_DILUTED, LAST_Q, 1.0, 1.0, 1.0, 1.0, 0.9, 0.8, 0.7, 0.6)
                    .quarterly(REVENUE, LAST_Q, 100, 100, 100, 100, 95, 90, 85, 80).build();
            ComponentScore s = c.score(input(f));
            assertThat(s.status()).isEqualTo(Status.FAIL);
            assertThat(s.points()).isZero();
        }

        @Test
        void missingQuarterlyStatementsAreInsufficientAndScoreZero() {
            ComponentScore s = c.score(input(FundamentalsSnapshot.empty("T", "none")));
            assertThat(s.status()).isEqualTo(Status.INSUFFICIENT_DATA);
            assertThat(s.points()).isZero();
            assertThat(s.missing()).anyMatch(m -> m.contains("quarterly EPS"));
        }

        @Test
        void missingPriorYearComparatorIsNotTreatedAsGrowth() {
            FundamentalsSnapshot f = TestFundamentals.of("T").quarterly(EPS_DILUTED, LAST_Q, 0.5, 1.0).build();
            ComponentScore s = c.score(input(f));
            assertThat(s.points()).isZero();
            assertThat(s.missing()).anyMatch(m -> m.contains("same quarter prior year"));
        }

        @Test
        void turnaroundFromLossIsFlaggedButNotScoredAsGrowth() {
            FundamentalsSnapshot f = TestFundamentals.of("T")
                    .quarterly(EPS_DILUTED, LAST_Q, -0.20, -0.1, 0.0, 0.1, 0.30).build();
            ComponentScore s = c.score(input(f));
            assertThat(s.warnings()).anyMatch(w -> w.contains("not meaningful"));
            assertThat(s.points()).isZero();
        }

        @Test
        void thresholdIsConfigurable() {
            props.setQuarterlyEpsGrowthPct(80);
            ComponentScore s = c.score(input(growthCompany()));
            assertThat(s.points()).isLessThan(20.0);
        }

        @Test
        void staleLatestQuarterIsWarned() {
            FundamentalsSnapshot f = TestFundamentals.of("T")
                    .quarterly(EPS_DILUTED, LocalDate.of(2025, 12, 31), 0.5, 0.6, 0.7, 0.8, 1.0).build();
            ComponentScore s = c.score(input(f));
            assertThat(s.warnings()).anyMatch(w -> w.toLowerCase().contains("stale"));
        }
    }

    @Nested
    class AnnualEarnings {
        final AnnualEarningsScorer a = new AnnualEarningsScorer(props);

        @Test
        void consistentHighGrowthWithStrongRoePasses() {
            ComponentScore s = a.score(input(growthCompany()));
            assertThat(s.status()).isEqualTo(Status.PASS);
            assertThat(s.points()).isEqualTo(15.0);
        }

        @Test
        void fewerThanThreeAnnualPeriodsIsInsufficient() {
            FundamentalsSnapshot f = TestFundamentals.of("T").annual(EPS_DILUTED, LAST_FY, 1.0, 2.0).build();
            ComponentScore s = a.score(input(f));
            assertThat(s.points()).isZero();
            assertThat(s.missing()).anyMatch(m -> m.contains("3 annual"));
        }

        @Test
        void decliningEarningsFail() {
            FundamentalsSnapshot f = TestFundamentals.of("T").annual(EPS_DILUTED, LAST_FY, 3.0, 2.5, 2.0, 1.5).build();
            ComponentScore s = a.score(input(f));
            assertThat(s.status()).isEqualTo(Status.FAIL);
        }

        @Test
        void missingRoeIsListedAndScoresZeroForThatCriterion() {
            FundamentalsSnapshot f = TestFundamentals.of("T").annual(EPS_DILUTED, LAST_FY, 1.0, 1.3, 1.7, 2.2).build();
            ComponentScore s = a.score(input(f));
            assertThat(s.missing()).anyMatch(m -> m.contains("ROE"));
            assertThat(s.points()).isEqualTo(12.0);
        }
    }

    @Nested
    class NewHighs {
        final NewHighsScorer n = new NewHighsScorer(props);

        @Test
        void nearHighScoresPriceComponentButCatalystStaysMissing() {
            ComponentScore s = n.score(input(growthCompany()));
            assertThat(s.points()).isEqualTo(5.0);
            assertThat(s.missing()).anyMatch(m -> m.toLowerCase().contains("catalyst"));
        }

        @Test
        void farBelowHighScoresZero() {
            TechnicalSnapshot down = ta.analyze(TestSeries.trend("T", 300, 100, -0.2, 1_000_000));
            CanSlimInput in = new CanSlimInput(growthCompany(), down, down, null, regime(MarketRegime.FAVORABLE), AS_OF);
            assertThat(n.score(in).points()).isZero();
        }
    }

    @Nested
    class SupplyDemand {
        final SupplyDemandScorer sd = new SupplyDemandScorer(props);

        @Test
        void liquidAccumulatingStockScores() {
            ComponentScore s = sd.score(input(growthCompany()));
            assertThat(s.points()).isGreaterThanOrEqualTo(8.0);
            assertThat(s.evidence()).anyMatch(e -> e.contains("Shares outstanding"));
            assertThat(s.missing()).anyMatch(m -> m.toLowerCase().contains("float"));
        }

        @Test
        void shortHistoryIsInsufficient() {
            TechnicalSnapshot t = ta.analyze(TestSeries.trend("T", 20, 30, 0.1, 1000));
            CanSlimInput in = new CanSlimInput(FundamentalsSnapshot.empty("T", "x"), t, t, null,
                    regime(MarketRegime.FAVORABLE), AS_OF);
            assertThat(sd.score(in).status()).isEqualTo(Status.INSUFFICIENT_DATA);
        }
    }

    @Nested
    class Leadership {
        final LeadershipScorer l = new LeadershipScorer(props);

        @Test
        void outperformingStockIsLeaderAndLabelledAsProxy() {
            ComponentScore s = l.score(input(growthCompany()));
            assertThat(s.status()).isEqualTo(Status.PASS);
            assertThat(s.evidence()).anyMatch(e -> e.contains("proxy"));
            assertThat(s.missing()).anyMatch(m -> m.toLowerCase().contains("peer"));
        }

        @Test
        void underperformingStockIsLaggard() {
            TechnicalSnapshot weak = ta.analyze(TestSeries.trend("T", 300, 100, -0.05, 1_000_000));
            TechnicalSnapshot bench = ta.analyze(TestSeries.trend("SPY", 300, 400, 0.05, 1_000_000));
            CanSlimInput in = new CanSlimInput(growthCompany(), weak, bench, null, regime(MarketRegime.FAVORABLE), AS_OF);
            ComponentScore s = l.score(in);
            assertThat(s.status()).isEqualTo(Status.FAIL);
            assertThat(s.points()).isZero();
        }

        @Test
        void missingBenchmarkIsInsufficient() {
            TechnicalSnapshot stock = ta.analyze(TestSeries.trend("T", 300, 30, 0.15, 1_000_000));
            CanSlimInput in = new CanSlimInput(growthCompany(), stock, null, null, regime(MarketRegime.FAVORABLE), AS_OF);
            assertThat(l.score(in).status()).isEqualTo(Status.INSUFFICIENT_DATA);
        }
    }

    @Nested
    class Institutional {
        final InstitutionalSponsorshipScorer i = new InstitutionalSponsorshipScorer(props);

        HoldingsSummary holdings(LocalDate filed, Change... changes) {
            List<HoldingsSummary.Position> ps = new java.util.ArrayList<>();
            for (int k = 0; k < changes.length; k++) {
                ps.add(new HoldingsSummary.Position("Mgr " + k, "000" + k, 1000, null, 2.0, changes[k], filed));
            }
            return new HoldingsSummary("T", filed.minusDays(45), filed, ps, null);
        }

        CanSlimInput with(HoldingsSummary h) {
            CanSlimInput base = input(growthCompany());
            return new CanSlimInput(base.fundamentals(), base.stock(), base.benchmark(), h, base.market(), AS_OF);
        }

        @Test
        void broadAndIncreasingSponsorshipPasses() {
            ComponentScore s = i.score(with(holdings(LocalDate.of(2026, 11, 1),
                    Change.NEW, Change.INCREASED, Change.INCREASED, Change.UNCHANGED)));
            assertThat(s.status()).isEqualTo(Status.PASS);
            assertThat(s.points()).isEqualTo(10.0);
        }

        @Test
        void noHoldingsDataIsInsufficientNotPassing() {
            ComponentScore s = i.score(input(growthCompany()));
            assertThat(s.status()).isEqualTo(Status.INSUFFICIENT_DATA);
            assertThat(s.points()).isZero();
        }

        @Test
        void netDistributionScoresLow() {
            ComponentScore s = i.score(with(holdings(LocalDate.of(2026, 11, 1),
                    Change.SOLD_OUT, Change.REDUCED, Change.REDUCED)));
            assertThat(s.points()).isLessThan(5.0);
        }

        @Test
        void staleFilingIsWarned() {
            ComponentScore s = i.score(with(holdings(LocalDate.of(2026, 2, 14), Change.NEW)));
            assertThat(s.warnings()).anyMatch(w -> w.toLowerCase().contains("stale"));
        }

        @Test
        void loadedDataWithNoTrackedHoldersScoresZeroNotInsufficient() {
            ComponentScore s = i.score(with(holdings(LocalDate.of(2026, 11, 1))));
            assertThat(s.status()).isNotEqualTo(Status.INSUFFICIENT_DATA);
            assertThat(s.points()).isZero();
            assertThat(s.warnings()).anyMatch(w -> w.contains("No tracked managers report"));
        }

        @Test
        void filingAfterAsOfDateIsIgnored() {
            ComponentScore s = i.score(with(holdings(LocalDate.of(2026, 12, 1), Change.NEW, Change.NEW, Change.NEW)));
            assertThat(s.status()).isEqualTo(Status.INSUFFICIENT_DATA);
        }
    }

    @Nested
    class MarketDirection {
        final MarketDirectionScorer m = new MarketDirectionScorer(props);

        CanSlimInput with(MarketRegime r) {
            CanSlimInput base = input(growthCompany());
            return new CanSlimInput(base.fundamentals(), base.stock(), base.benchmark(), null, regime(r), AS_OF);
        }

        @Test
        void mapsRegimeToPoints() {
            assertThat(m.score(with(MarketRegime.FAVORABLE)).points()).isEqualTo(20.0);
            assertThat(m.score(with(MarketRegime.UNCERTAIN)).points()).isEqualTo(10.0);
            assertThat(m.score(with(MarketRegime.UNFAVORABLE)).points()).isZero();
        }

        @Test
        void unknownRegimeIsInsufficientAndZero() {
            ComponentScore s = m.score(with(MarketRegime.UNKNOWN));
            assertThat(s.status()).isEqualTo(Status.INSUFFICIENT_DATA);
            assertThat(s.points()).isZero();
        }
    }

    @Nested
    class Aggregate {
        @Test
        void totalIsSumOfComponentsAndWithinBounds() {
            CanSlimScorer scorer = CanSlimScorer.withDefaults(props);
            CanSlimResult r = scorer.score(input(growthCompany()));
            assertThat(r.components()).hasSize(7);
            double sum = r.components().stream().mapToDouble(ComponentScore::points).sum();
            assertThat(r.total()).isCloseTo(sum, org.assertj.core.api.Assertions.within(0.01));
            assertThat(r.total()).isBetween(0.0, 100.0);
            assertThat(r.completenessPct()).isBetween(0.0, 100.0);
        }

        @Test
        void customWeightsAreRespected() {
            props.getWeights().setM(40);
            props.getWeights().setC(0);
            CanSlimResult r = CanSlimScorer.withDefaults(props).score(input(growthCompany()));
            ComponentScore m = r.components().stream().filter(c -> c.key().equals("M")).findFirst().orElseThrow();
            ComponentScore c = r.components().stream().filter(x -> x.key().equals("C")).findFirst().orElseThrow();
            assertThat(m.maxPoints()).isEqualTo(40.0);
            assertThat(c.points()).isZero();
            assertThat(r.total()).isBetween(0.0, 100.0);
        }
    }
}
