package com.lhakpa.stock_analyzer11102026.analysis.health;

import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult.BalanceSheetType;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult.ComponentStatus;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult.HealthComponent;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult.Rating;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.testsupport.TestFundamentals;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class FinancialHealthScorerTest {

    static final LocalDate FY = LocalDate.of(2025, 12, 31);
    final FinancialHealthScorer scorer = new FinancialHealthScorer();

    static TestFundamentals strongIndustrial() {
        return TestFundamentals.of("GOOD")
                .instant(Metric.STOCKHOLDERS_EQUITY, FY, 100)
                .instant(Metric.LONG_TERM_DEBT, FY, 30)
                .instant(Metric.TOTAL_ASSETS, FY, 200)
                .instant(Metric.CURRENT_ASSETS, FY, 80)
                .instant(Metric.CURRENT_LIABILITIES, FY, 40)
                .instant(Metric.CASH, FY, 20)
                .instant(Metric.SHARES_OUTSTANDING, FY, 10)
                .annual(Metric.REVENUE, FY, 400, 500)
                .annual(Metric.GROSS_PROFIT, FY, 200, 250)
                .annual(Metric.OPERATING_INCOME, FY, 90, 125)
                .annual(Metric.NET_INCOME, FY, 60, 90)
                .annual(Metric.EPS_DILUTED, FY, 6, 9)
                .annual(Metric.INTEREST_EXPENSE, FY, 5, 5)
                .annual(Metric.OPERATING_CASH_FLOW, FY, 80, 110)
                .annual(Metric.CAPEX, FY, 20, 20);
    }

    static HealthComponent component(FinancialHealthResult r, String key) {
        return r.components().stream().filter(c -> c.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void strongIndustrialEarnsFullMarksWithTraceableMetrics() {
        FinancialHealthResult r = scorer.score(strongIndustrial().build(), 50.0);

        assertThat(r.score()).isEqualTo(100.0);
        assertThat(r.rating()).isEqualTo(Rating.STRONG);
        assertThat(r.completenessPct()).isEqualTo(100.0);
        assertThat(r.balanceSheetType()).isEqualTo(BalanceSheetType.CLASSIFIED);
        assertThat(r.metric("debtToEquity").value()).isCloseTo(0.3, within(1e-9));
        assertThat(r.metric("debtToAssets").value()).isCloseTo(0.15, within(1e-9));
        assertThat(r.metric("currentRatio").value()).isCloseTo(2.0, within(1e-9));
        assertThat(r.metric("netDebt").value()).isCloseTo(10.0, within(1e-9));
        assertThat(r.metric("grossMargin").value()).isCloseTo(0.5, within(1e-9));
        assertThat(r.metric("operatingMargin").value()).isCloseTo(0.25, within(1e-9));
        assertThat(r.metric("netMargin").value()).isCloseTo(0.18, within(1e-9));
        assertThat(r.metric("returnOnEquity").value()).isCloseTo(0.9, within(1e-9));
        assertThat(r.metric("freeCashFlow").value()).isCloseTo(90.0, within(1e-9));
        assertThat(r.metric("cashConversion").value()).isCloseTo(1.0, within(1e-9));
        assertThat(r.metric("interestCoverage").value()).isCloseTo(25.0, within(1e-9));
        assertThat(r.metric("operatingMargin").periodEnd()).isEqualTo(FY);
        assertThat(r.metric("operatingMargin").filed()).isEqualTo(FY.plusDays(60));
        assertThat(r.notes()).anyMatch(n -> n.contains("Free cash flow improved"));
    }

    @Test
    void valuationIsReportedButNeverScored() {
        FinancialHealthResult r = scorer.score(strongIndustrial().build(), 50.0);

        assertThat(r.valuation().priceToEarnings()).isCloseTo(50.0 / 9, within(1e-9));
        assertThat(r.valuation().priceToSales()).isCloseTo(1.0, within(1e-9));
        assertThat(r.valuation().priceToBook()).isCloseTo(5.0, within(1e-9));
        assertThat(r.valuation().marketCap()).isCloseTo(500.0, within(1e-9));
        assertThat(r.valuation().unavailable()).anyMatch(s -> s.contains("Forward P/E"));
        assertThat(scorer.score(strongIndustrial().build(), 5000.0).score()).isEqualTo(100.0);
    }

    @Test
    void negativeEarningsMakePeNotMeaningfulRatherThanNegative() {
        FundamentalsSnapshot f = TestFundamentals.of("LOSS")
                .instant(Metric.SHARES_OUTSTANDING, FY, 10)
                .annual(Metric.EPS_DILUTED, FY, -1)
                .build();

        FinancialHealthResult r = scorer.score(f, 20.0);

        assertThat(r.valuation().priceToEarnings()).isNull();
        assertThat(r.valuation().unavailable()).anyMatch(s -> s.contains("P/E not meaningful"));
    }

    @Test
    void weakLeveragedLossMakerScoresLow() {
        FundamentalsSnapshot f = TestFundamentals.of("WEAK")
                .instant(Metric.STOCKHOLDERS_EQUITY, FY, 50)
                .instant(Metric.LONG_TERM_DEBT, FY, 200)
                .instant(Metric.TOTAL_ASSETS, FY, 300)
                .instant(Metric.CURRENT_ASSETS, FY, 30)
                .instant(Metric.CURRENT_LIABILITIES, FY, 40)
                .annual(Metric.REVENUE, FY, 100)
                .annual(Metric.OPERATING_INCOME, FY, -5)
                .annual(Metric.NET_INCOME, FY, -10)
                .annual(Metric.INTEREST_EXPENSE, FY, 8)
                .annual(Metric.OPERATING_CASH_FLOW, FY, -5)
                .annual(Metric.CAPEX, FY, 10)
                .build();

        FinancialHealthResult r = scorer.score(f, null);

        assertThat(r.rating()).isEqualTo(Rating.WEAK);
        assertThat(r.score()).isLessThan(15.0);
        assertThat(component(r, "LEVERAGE").status()).isEqualTo(ComponentStatus.FAIL);
        assertThat(component(r, "CASH_FLOW").points()).isZero();
    }

    @Test
    void negativeEquityFailsLeverageWithoutComputingAMisleadingRatio() {
        FundamentalsSnapshot f = strongIndustrial().instant(Metric.STOCKHOLDERS_EQUITY, FY.plusDays(1), -20).build();

        FinancialHealthResult r = scorer.score(f, null);

        HealthComponent lev = component(r, "LEVERAGE");
        assertThat(lev.points()).isZero();
        assertThat(lev.evidence()).anyMatch(e -> e.contains("Negative stockholders' equity"));
        assertThat(r.metric("debtToEquity")).isNull();
    }

    @Test
    void unclassifiedBalanceSheetMarksBankStyleMetricsNotApplicable() {
        FundamentalsSnapshot bank = TestFundamentals.of("BANK")
                .instant(Metric.STOCKHOLDERS_EQUITY, FY, 100)
                .instant(Metric.LONG_TERM_DEBT, FY, 900)
                .instant(Metric.TOTAL_ASSETS, FY, 1200)
                .annual(Metric.REVENUE, FY, 100)
                .annual(Metric.OPERATING_INCOME, FY, 30)
                .annual(Metric.NET_INCOME, FY, 15)
                .annual(Metric.INTEREST_EXPENSE, FY, 40)
                .annual(Metric.OPERATING_CASH_FLOW, FY, 20)
                .annual(Metric.CAPEX, FY, 2)
                .build();

        FinancialHealthResult r = scorer.score(bank, null);

        assertThat(r.balanceSheetType()).isEqualTo(BalanceSheetType.UNCLASSIFIED);
        assertThat(component(r, "LEVERAGE").status()).isEqualTo(ComponentStatus.NOT_APPLICABLE);
        assertThat(component(r, "LIQUIDITY").status()).isEqualTo(ComponentStatus.NOT_APPLICABLE);
        assertThat(component(r, "INTEREST_COVERAGE").status()).isEqualTo(ComponentStatus.NOT_APPLICABLE);
        assertThat(r.completenessPct()).isEqualTo(100.0);
        assertThat(r.score()).isGreaterThan(50.0);
    }

    @Test
    void missingInputsAreExcludedNotScoredAsZero() {
        FundamentalsSnapshot f = strongIndustrial().build();
        FundamentalsSnapshot noDebtTag = new FundamentalsSnapshot(f.ticker(), f.companyName(),
                f.facts().stream().filter(x -> x.metric() != Metric.LONG_TERM_DEBT
                        && x.metric() != Metric.INTEREST_EXPENSE).toList(), null);

        FinancialHealthResult r = scorer.score(noDebtTag, null);

        assertThat(component(r, "LEVERAGE").status()).isEqualTo(ComponentStatus.INSUFFICIENT_DATA);
        assertThat(component(r, "INTEREST_COVERAGE").status()).isEqualTo(ComponentStatus.INSUFFICIENT_DATA);
        assertThat(r.score()).isEqualTo(100.0);
        assertThat(r.completenessPct()).isCloseTo(65.0, within(1e-9));
    }

    @Test
    void staleCapexIsNeverCombinedWithCurrentCashFlowOrEarnings() {
        FundamentalsSnapshot f = TestFundamentals.of("NVDA-LIKE")
                .instant(Metric.STOCKHOLDERS_EQUITY, FY, 100)
                .annual(Metric.REVENUE, FY, 500)
                .annual(Metric.OPERATING_INCOME, FY, 125)
                .annual(Metric.NET_INCOME, FY, 90)
                .annual(Metric.OPERATING_CASH_FLOW, FY.minusYears(14), 9, 10, 11)
                .annual(Metric.OPERATING_CASH_FLOW, FY, 110)
                .annual(Metric.CAPEX, FY.minusYears(14), 1, 2, 3)
                .build();

        FinancialHealthResult r = scorer.score(f, null);

        assertThat(component(r, "CASH_FLOW").status()).isEqualTo(ComponentStatus.INSUFFICIENT_DATA);
        assertThat(r.metric("freeCashFlow")).isNull();
        assertThat(r.metric("cashConversion")).isNull();
    }

    @Test
    void staleBalanceSheetValuesAreTreatedAsMissing() {
        FundamentalsSnapshot f = strongIndustrial().build();
        FundamentalsSnapshot staleDebt = new FundamentalsSnapshot(f.ticker(), f.companyName(),
                java.util.stream.Stream.concat(
                        f.facts().stream().filter(x -> x.metric() != Metric.LONG_TERM_DEBT),
                        TestFundamentals.of("X").instant(Metric.LONG_TERM_DEBT, FY.minusYears(10), 5).build()
                                .facts().stream()).toList(), null);

        FinancialHealthResult r = scorer.score(staleDebt, null);

        assertThat(component(r, "LEVERAGE").status()).isEqualTo(ComponentStatus.INSUFFICIENT_DATA);
        assertThat(r.metric("debtToEquity")).isNull();
        assertThat(r.notes()).anyMatch(n -> n.contains("stale"));
    }

    @Test
    void tooLittleDataYieldsInsufficientDataWithNoScore() {
        FundamentalsSnapshot f = TestFundamentals.of("THIN").annual(Metric.REVENUE, FY, 100).build();

        FinancialHealthResult r = scorer.score(f, null);

        assertThat(r.rating()).isEqualTo(Rating.INSUFFICIENT_DATA);
        assertThat(r.score()).isNull();
    }

    @Test
    void usesOnlyFactsFiledByTheAsOfDate() {
        FundamentalsSnapshot f = strongIndustrial().build().asOf(FY.plusDays(45));

        FinancialHealthResult r = scorer.score(f, null);

        assertThat(r.metric("operatingMargin").periodEnd()).isEqualTo(FY.minusYears(1));
        assertThat(r.metric("operatingMargin").value()).isCloseTo(90.0 / 400, within(1e-9));
        assertThat(r.metric("operatingMargin").filed()).isBeforeOrEqualTo(FY.plusDays(45));
        assertThat(r.metric("currentRatio").filed()).isEqualTo(FY.plusDays(30));
    }
}
