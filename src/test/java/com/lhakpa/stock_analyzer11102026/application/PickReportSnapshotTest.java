package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.PeriodType;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PickReportSnapshotTest {

    static final LocalDate SCAN = LocalDate.of(2026, 11, 10);

    static FinancialFact fact(Metric m, LocalDate end, double value, LocalDate filed) {
        return new FinancialFact(m, PeriodType.QUARTER, end.minusMonths(3).plusDays(1), end, end.getYear(), "Q",
                value, filed, "10-Q", false);
    }

    static FundamentalsSnapshot snapshot(List<FinancialFact> facts) {
        return new FundamentalsSnapshot("X", "X Corp", facts, new DataSourceInfo("test", null, null, false, null));
    }

    @Test
    void missingFundamentalsGiveNoQuartersRatherThanInventedOnes() {
        assertThat(PickReportSnapshot.quarters(FundamentalsSnapshot.empty("X", "not filed"), SCAN)).isEmpty();
        assertThat(PickReportSnapshot.quarters(null, SCAN)).isEmpty();
    }

    @Test
    void aMissingMetricStaysNullAndLossesKeepTheirSign() {
        LocalDate q1 = LocalDate.of(2026, 3, 31);
        LocalDate q2 = LocalDate.of(2026, 6, 30);
        var quarters = PickReportSnapshot.quarters(snapshot(List.of(
                fact(Metric.EPS_DILUTED, q1, -0.42, q1.plusDays(30)),
                fact(Metric.EPS_DILUTED, q2, 0.15, q2.plusDays(30)),
                fact(Metric.REVENUE, q2, 1.2e9, q2.plusDays(31)))), SCAN);

        assertThat(quarters).containsExactly(
                new PickReportSnapshot.Quarter(q1, q1.plusDays(30), -0.42, null),
                new PickReportSnapshot.Quarter(q2, q2.plusDays(31), 0.15, 1.2e9));
    }

    @Test
    void onlyFiguresFiledByTheScanDateAndAtMostEightQuartersAreKept() {
        List<FinancialFact> facts = new ArrayList<>();
        LocalDate end = LocalDate.of(2024, 3, 31);
        for (int i = 0; i < 10; i++) {
            facts.add(fact(Metric.EPS_DILUTED, end, i, end.plusDays(30)));
            end = end.plusMonths(3).withDayOfMonth(1).plusMonths(1).minusDays(1);
        }
        // Q3 2026 (period end 2026-09-30) is filed after the scan date: the scan could not have seen it
        facts.add(fact(Metric.EPS_DILUTED, LocalDate.of(2026, 9, 30), 99, SCAN.plusDays(1)));

        var quarters = PickReportSnapshot.quarters(snapshot(facts), SCAN);

        assertThat(quarters).hasSize(PickReportSnapshot.QUARTERS);
        assertThat(quarters).allSatisfy(q -> assertThat(q.filed()).isBeforeOrEqualTo(SCAN));
        assertThat(quarters).extracting(PickReportSnapshot.Quarter::eps).doesNotContain(99.0);
        assertThat(quarters.get(0).periodEnd()).isBefore(quarters.get(7).periodEnd());
    }
}
