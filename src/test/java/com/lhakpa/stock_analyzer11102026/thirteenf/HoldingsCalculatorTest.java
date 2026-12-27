package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary.Change;
import com.lhakpa.stock_analyzer11102026.thirteenf.HoldingsCalculator.StoredFiling;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.Holding;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HoldingsCalculatorTest {

    static final LocalDate Q1 = LocalDate.of(2026, 3, 31);
    static final LocalDate Q2 = LocalDate.of(2026, 6, 30);

    static Holding h(String cusip, long shares, long value) {
        return new Holding(cusip, cusip + " INC", "COM", shares, value);
    }

    static StoredFiling filing(String acc, LocalDate period, LocalDate filed, String amendmentType, Holding... rows) {
        return new StoredFiling(acc, period, filed, amendmentType, List.of(rows));
    }

    @Test
    @DisplayName("a 'new holdings' amendment adds rows to the original filing")
    void newHoldingsAmendmentAdds() {
        var periods = HoldingsCalculator.effectivePeriods(List.of(
                filing("a1", Q1, LocalDate.of(2026, 5, 15), null, h("AAA", 100, 1000)),
                filing("a2", Q1, LocalDate.of(2026, 8, 14), ThirteenFParser.NEW_HOLDINGS, h("BBB", 50, 3000))));
        var q1 = periods.get(Q1);
        assertThat(q1.positions()).containsOnlyKeys("AAA", "BBB");
        assertThat(q1.totalValueUsd()).isEqualTo(4000);
        assertThat(q1.positions().get("BBB").filingDate()).isEqualTo(LocalDate.of(2026, 8, 14));
        assertThat(q1.positions().get("AAA").filingDate()).isEqualTo(LocalDate.of(2026, 5, 15));
    }

    @Test
    @DisplayName("a restatement replaces every earlier filing for that period")
    void restatementReplaces() {
        var periods = HoldingsCalculator.effectivePeriods(List.of(
                filing("a1", Q1, LocalDate.of(2026, 5, 15), null, h("AAA", 100, 1000), h("CCC", 1, 10)),
                filing("a2", Q1, LocalDate.of(2026, 6, 1), ThirteenFParser.RESTATEMENT, h("AAA", 120, 1200))));
        assertThat(periods.get(Q1).positions()).containsOnlyKeys("AAA");
        assertThat(periods.get(Q1).positions().get("AAA").shares()).isEqualTo(120);
    }

    @Test
    void filingsAreAppliedInFiledOrderRegardlessOfInputOrder() {
        var periods = HoldingsCalculator.effectivePeriods(List.of(
                filing("a2", Q1, LocalDate.of(2026, 6, 1), ThirteenFParser.RESTATEMENT, h("AAA", 120, 1200)),
                filing("a1", Q1, LocalDate.of(2026, 5, 15), null, h("AAA", 100, 1000))));
        assertThat(periods.get(Q1).positions().get("AAA").shares()).isEqualTo(120);
    }

    @Test
    @DisplayName("quarter-over-quarter changes are classified per CUSIP")
    void changesBetweenPeriods() {
        var periods = HoldingsCalculator.effectivePeriods(List.of(
                filing("q1", Q1, LocalDate.of(2026, 5, 15), null,
                        h("INC", 100, 100), h("RED", 100, 100), h("SAM", 100, 100), h("OUT", 100, 100)),
                filing("q2", Q2, LocalDate.of(2026, 8, 14), null,
                        h("INC", 150, 150), h("RED", 40, 40), h("SAM", 100, 100), h("NEW", 10, 10))));
        Map<String, HoldingsCalculator.PositionChange> c = HoldingsCalculator.changes(periods, Q2);
        assertThat(c.get("INC").change()).isEqualTo(Change.INCREASED);
        assertThat(c.get("INC").sharesChangePct()).isEqualTo(50.0);
        assertThat(c.get("RED").change()).isEqualTo(Change.REDUCED);
        assertThat(c.get("RED").sharesChangePct()).isEqualTo(-60.0);
        assertThat(c.get("SAM").change()).isEqualTo(Change.UNCHANGED);
        assertThat(c.get("NEW").change()).isEqualTo(Change.NEW);
        assertThat(c.get("NEW").sharesChangePct()).isNull();
        assertThat(c.get("OUT").change()).isEqualTo(Change.SOLD_OUT);
        assertThat(c.get("OUT").shares()).isZero();
        assertThat(c.get("OUT").filingDate()).isEqualTo(LocalDate.of(2026, 8, 14));
    }

    @Test
    @DisplayName("without an earlier quarter, positions are UNCHANGED rather than claimed as NEW")
    void firstLoadedPeriodIsNotNew() {
        var periods = HoldingsCalculator.effectivePeriods(List.of(
                filing("q2", Q2, LocalDate.of(2026, 8, 14), null, h("AAA", 10, 10))));
        var c = HoldingsCalculator.changes(periods, Q2);
        assertThat(c.get("AAA").change()).isEqualTo(Change.UNCHANGED);
        assertThat(c.get("AAA").sharesChangePct()).isNull();
    }

    @Test
    void portfolioWeightUsesTheFilingTotal() {
        var periods = HoldingsCalculator.effectivePeriods(List.of(
                filing("q2", Q2, LocalDate.of(2026, 8, 14), null, h("AAA", 1, 750), h("BBB", 1, 250))));
        assertThat(HoldingsCalculator.changes(periods, Q2).get("AAA").weightPct()).isEqualTo(75.0);
    }
}
