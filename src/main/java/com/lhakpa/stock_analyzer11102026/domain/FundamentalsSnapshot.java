package com.lhakpa.stock_analyzer11102026.domain;

import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.PeriodType;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** All known financial facts for a company, with point-in-time filtering. */
public record FundamentalsSnapshot(String ticker, String companyName, List<FinancialFact> facts, DataSourceInfo source) {

    public FundamentalsSnapshot {
        facts = List.copyOf(facts);
    }

    public static FundamentalsSnapshot empty(String ticker, String reason) {
        return new FundamentalsSnapshot(ticker, null, List.of(), new DataSourceInfo("none", null, null, false, reason));
    }

    /** Facts that were publicly filed on or before {@code date}. */
    public FundamentalsSnapshot asOf(LocalDate date) {
        return new FundamentalsSnapshot(ticker, companyName,
                facts.stream().filter(f -> f.filed() != null && !f.filed().isAfter(date)).toList(), source);
    }

    public List<FinancialFact> quarterly(Metric metric) {
        return latestVersionPerPeriod(metric, PeriodType.QUARTER);
    }

    public List<FinancialFact> annual(Metric metric) {
        return latestVersionPerPeriod(metric, PeriodType.ANNUAL);
    }

    public List<FinancialFact> instants(Metric metric) {
        return latestVersionPerPeriod(metric, PeriodType.INSTANT);
    }

    public Optional<FinancialFact> latestInstant(Metric metric) {
        List<FinancialFact> l = instants(metric);
        return l.isEmpty() ? Optional.empty() : Optional.of(l.get(l.size() - 1));
    }

    /** Latest instant value dated on or before {@code date}. */
    public Optional<FinancialFact> instantAtOrBefore(Metric metric, LocalDate date) {
        return instants(metric).stream().filter(f -> !f.periodEnd().isAfter(date)).reduce((a, b) -> b);
    }

    /** The quarter ending roughly one year (±25 days) before {@code current}. */
    public Optional<FinancialFact> sameQuarterPriorYear(FinancialFact current) {
        return quarterly(current.metric()).stream()
                .filter(f -> Math.abs(ChronoUnit.DAYS.between(f.periodEnd(), current.periodEnd()) - 365) <= 25)
                .findFirst();
    }

    public boolean isEmpty() {
        return facts.isEmpty();
    }

    private List<FinancialFact> latestVersionPerPeriod(Metric metric, PeriodType type) {
        Map<LocalDate, FinancialFact> byEnd = new LinkedHashMap<>();
        facts.stream()
                .filter(f -> f.metric() == metric && f.periodType() == type)
                .sorted(Comparator.comparing(FinancialFact::filed, Comparator.nullsFirst(Comparator.naturalOrder())))
                .forEach(f -> byEnd.put(f.periodEnd(), f));
        return byEnd.values().stream().sorted(Comparator.comparing(FinancialFact::periodEnd)).toList();
    }
}
