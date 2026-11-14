package com.lhakpa.stock_analyzer11102026.testsupport;

import com.lhakpa.stock_analyzer11102026.domain.FinancialFact;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.PeriodType;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Builder for fundamentals fixtures. Values are given oldest-first; periods are spaced back from the last end date. */
public final class TestFundamentals {

    private final String ticker;
    private final List<FinancialFact> facts = new ArrayList<>();

    private TestFundamentals(String ticker) {
        this.ticker = ticker;
    }

    public static TestFundamentals of(String ticker) {
        return new TestFundamentals(ticker);
    }

    public TestFundamentals quarterly(Metric m, LocalDate lastEnd, double... oldestFirst) {
        for (int i = 0; i < oldestFirst.length; i++) {
            LocalDate end = lastEnd.minusMonths(3L * (oldestFirst.length - 1 - i));
            facts.add(new FinancialFact(m, PeriodType.QUARTER, end.minusMonths(3).plusDays(1), end, null, null,
                    oldestFirst[i], end.plusDays(30), "10-Q", false));
        }
        return this;
    }

    public TestFundamentals annual(Metric m, LocalDate lastEnd, double... oldestFirst) {
        for (int i = 0; i < oldestFirst.length; i++) {
            LocalDate end = lastEnd.minusYears(oldestFirst.length - 1 - i);
            facts.add(new FinancialFact(m, PeriodType.ANNUAL, end.minusYears(1).plusDays(1), end, end.getYear(), "FY",
                    oldestFirst[i], end.plusDays(60), "10-K", false));
        }
        return this;
    }

    public TestFundamentals instant(Metric m, LocalDate date, double value) {
        facts.add(new FinancialFact(m, PeriodType.INSTANT, null, date, null, null, value, date.plusDays(30), "10-K", false));
        return this;
    }

    public FundamentalsSnapshot build() {
        return new FundamentalsSnapshot(ticker, ticker + " Inc", facts, null);
    }
}
