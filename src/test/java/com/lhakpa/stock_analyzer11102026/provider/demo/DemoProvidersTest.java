package com.lhakpa.stock_analyzer11102026.provider.demo;

import com.lhakpa.stock_analyzer11102026.domain.FinancialFact;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DemoProvidersTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-10T21:00:00Z"), ZoneOffset.UTC);
    static final LocalDate TODAY = LocalDate.of(2026, 11, 10);

    final DemoMarketDataProvider market = new DemoMarketDataProvider(CLOCK);
    final DemoFundamentalsProvider fundamentals = new DemoFundamentalsProvider(CLOCK);
    final DemoInstitutionalDataProvider institutional = new DemoInstitutionalDataProvider(CLOCK);

    @Test
    void priceDataIsDeterministicValidAndLabelledSynthetic() {
        PriceSeries a = market.dailyBars("AAPL", TODAY.minusYears(2), TODAY);
        PriceSeries b = market.dailyBars("AAPL", TODAY.minusYears(2), TODAY);

        assertThat(a.bars()).isEqualTo(b.bars());
        assertThat(a.size()).isGreaterThan(400);
        assertThat(a.bars()).allMatch(PriceBar::isValid);
        assertThat(a.source().synthetic()).isTrue();
        assertThat(a.source().source()).containsIgnoringCase("synthetic");
        assertThat(a.last().date()).isBeforeOrEqualTo(TODAY);
    }

    @Test
    void benchmarksAreAvailable() {
        assertThat(market.dailyBars("SPY", TODAY.minusYears(2), TODAY).size()).isGreaterThan(400);
        assertThat(market.dailyBars("QQQ", TODAY.minusYears(2), TODAY).size()).isGreaterThan(400);
    }

    @Test
    void unknownTickersAreNotInvented() {
        assertThatThrownBy(() -> market.dailyBars("ZZZZ", TODAY.minusYears(1), TODAY))
                .isInstanceOf(TickerNotFoundException.class);
        assertThatThrownBy(() -> fundamentals.fundamentals("ZZZZ")).isInstanceOf(TickerNotFoundException.class);
        assertThat(institutional.holdings("ZZZZ")).isEmpty();
    }

    @Test
    void fundamentalsAreFiledInThePastAndSynthetic() {
        FundamentalsSnapshot f = fundamentals.fundamentals("MSFT");
        assertThat(f.quarterly(Metric.EPS_DILUTED)).hasSizeGreaterThanOrEqualTo(8);
        assertThat(f.annual(Metric.EPS_DILUTED)).hasSizeGreaterThanOrEqualTo(3);
        assertThat(f.facts()).allMatch(x -> !x.filed().isAfter(TODAY));
        assertThat(f.facts()).allMatch(x -> x.filed().isAfter(x.periodEnd()));
        assertThat(f.source().synthetic()).isTrue();
        assertThat(f.quarterly(Metric.EPS_DILUTED)).extracting(FinancialFact::form).contains("10-Q");
    }

    @Test
    void holdingsUseFictionalManagersAndRespectFilingLag() {
        HoldingsSummary h = institutional.holdings("AAPL").orElseThrow();
        assertThat(h.positions()).allMatch(p -> p.managerName().startsWith("Demo"));
        assertThat(h.latestFilingDate()).isAfter(h.periodOfReport());
        assertThat(h.latestFilingDate()).isBeforeOrEqualTo(TODAY);
        assertThat(h.source().synthetic()).isTrue();
    }
}
