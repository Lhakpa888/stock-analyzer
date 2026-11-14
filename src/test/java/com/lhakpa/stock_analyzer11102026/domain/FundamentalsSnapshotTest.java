package com.lhakpa.stock_analyzer11102026.domain;

import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.PeriodType;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FundamentalsSnapshotTest {

    private static FinancialFact eps(String end, double v, String filed) {
        LocalDate e = LocalDate.parse(end);
        return new FinancialFact(Metric.EPS_DILUTED, PeriodType.QUARTER, e.minusDays(90), e, null, null, v,
                LocalDate.parse(filed), "10-Q", false);
    }

    private static FundamentalsSnapshot snapshot(FinancialFact... facts) {
        return new FundamentalsSnapshot("TEST", "Test Co", List.of(facts), null);
    }

    @Test
    void asOfHidesFactsFiledAfterTheDecisionDate() {
        FundamentalsSnapshot s = snapshot(eps("2026-03-31", 1.0, "2026-05-01"), eps("2026-06-30", 1.2, "2026-08-01"));
        List<FinancialFact> visible = s.asOf(LocalDate.parse("2026-07-15")).quarterly(Metric.EPS_DILUTED);
        assertThat(visible).extracting(FinancialFact::value).containsExactly(1.0);
    }

    @Test
    void restatementOnlyVisibleAfterItsFilingDate() {
        FundamentalsSnapshot s = snapshot(eps("2026-03-31", 1.0, "2026-05-01"), eps("2026-03-31", 0.8, "2026-09-01"));
        assertThat(s.asOf(LocalDate.parse("2026-06-01")).quarterly(Metric.EPS_DILUTED))
                .extracting(FinancialFact::value).containsExactly(1.0);
        assertThat(s.asOf(LocalDate.parse("2026-10-01")).quarterly(Metric.EPS_DILUTED))
                .extracting(FinancialFact::value).containsExactly(0.8);
    }

    @Test
    void duplicateFilingsOfSamePeriodCollapseToOne() {
        FundamentalsSnapshot s = snapshot(eps("2026-03-31", 1.0, "2026-05-01"), eps("2026-03-31", 1.0, "2027-02-01"));
        assertThat(s.quarterly(Metric.EPS_DILUTED)).hasSize(1);
    }

    @Test
    void quarterlyIsSortedOldestFirst() {
        FundamentalsSnapshot s = snapshot(eps("2026-06-30", 2, "2026-08-01"), eps("2026-03-31", 1, "2026-05-01"));
        assertThat(s.quarterly(Metric.EPS_DILUTED)).extracting(FinancialFact::value).containsExactly(1.0, 2.0);
    }

    @Test
    void findsSameQuarterOfPriorYear() {
        FinancialFact lastYear = eps("2025-06-28", 0.5, "2025-08-01");
        FinancialFact current = eps("2026-06-27", 1.0, "2026-08-01");
        FundamentalsSnapshot s = snapshot(lastYear, eps("2025-12-27", 0.7, "2026-02-01"), current);
        assertThat(s.sameQuarterPriorYear(current)).contains(lastYear);
    }

    @Test
    void emptySnapshotHasNoFacts() {
        assertThat(FundamentalsSnapshot.empty("X", "unavailable").quarterly(Metric.EPS_DILUTED)).isEmpty();
    }
}
