package com.lhakpa.stock_analyzer11102026.provider.sec;

import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.PeriodType;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Parses SEC EDGAR XBRL "companyfacts" JSON into point-in-time {@link FinancialFact}s.
 * <ul>
 *   <li>Durations of 80–100 days are quarters, 350–380 days are fiscal years; year-to-date durations are ignored.</li>
 *   <li>Identical values re-reported in later filings keep the original (earliest) filing date.</li>
 *   <li>Q4 is derived as FY minus Q1–Q3 when not reported, and flagged {@code derived}.</li>
 * </ul>
 */
public class SecCompanyFactsParser {

    private record Tag(String taxonomy, String name, String unit) {
    }

    private static final Map<Metric, List<Tag>> TAGS = new LinkedHashMap<>();

    static {
        TAGS.put(Metric.EPS_DILUTED, List.of(new Tag("us-gaap", "EarningsPerShareDiluted", "USD/shares"),
                new Tag("us-gaap", "EarningsPerShareBasic", "USD/shares")));
        TAGS.put(Metric.REVENUE, List.of(
                new Tag("us-gaap", "RevenueFromContractWithCustomerExcludingAssessedTax", "USD"),
                new Tag("us-gaap", "Revenues", "USD"),
                new Tag("us-gaap", "SalesRevenueNet", "USD")));
        TAGS.put(Metric.NET_INCOME, List.of(new Tag("us-gaap", "NetIncomeLoss", "USD")));
        TAGS.put(Metric.STOCKHOLDERS_EQUITY, List.of(new Tag("us-gaap", "StockholdersEquity", "USD")));
        TAGS.put(Metric.SHARES_OUTSTANDING, List.of(new Tag("dei", "EntityCommonStockSharesOutstanding", "shares")));
        TAGS.put(Metric.TOTAL_ASSETS, List.of(new Tag("us-gaap", "Assets", "USD")));
        TAGS.put(Metric.CURRENT_ASSETS, List.of(new Tag("us-gaap", "AssetsCurrent", "USD")));
        TAGS.put(Metric.CURRENT_LIABILITIES, List.of(new Tag("us-gaap", "LiabilitiesCurrent", "USD")));
        TAGS.put(Metric.CASH, List.of(new Tag("us-gaap", "CashAndCashEquivalentsAtCarryingValue", "USD")));
        TAGS.put(Metric.LONG_TERM_DEBT, List.of(new Tag("us-gaap", "LongTermDebt", "USD"),
                new Tag("us-gaap", "LongTermDebtNoncurrent", "USD")));
        TAGS.put(Metric.GROSS_PROFIT, List.of(new Tag("us-gaap", "GrossProfit", "USD")));
        TAGS.put(Metric.OPERATING_INCOME, List.of(new Tag("us-gaap", "OperatingIncomeLoss", "USD")));
        TAGS.put(Metric.INTEREST_EXPENSE, List.of(new Tag("us-gaap", "InterestExpense", "USD"),
                new Tag("us-gaap", "InterestExpenseNonoperating", "USD")));
        TAGS.put(Metric.OPERATING_CASH_FLOW, List.of(
                new Tag("us-gaap", "NetCashProvidedByUsedInOperatingActivities", "USD")));
        TAGS.put(Metric.CAPEX, List.of(new Tag("us-gaap", "PaymentsToAcquirePropertyPlantAndEquipment", "USD"),
                new Tag("us-gaap", "PaymentsToAcquireProductiveAssets", "USD")));
    }

    /** Diluted EPS falls back to basic only when the company never reports diluted EPS. */
    private static final Set<Metric> FIRST_TAG_ONLY = EnumSet.of(Metric.EPS_DILUTED);

    /**
     * Alternative tags differ slightly in scope, so values are never merged for the same period: a later tag only
     * fills periods the preferred tags lack (companies switch tags over the years).
     */
    private static final Set<Metric> FALLBACK_PER_PERIOD = EnumSet.of(Metric.LONG_TERM_DEBT,
            Metric.INTEREST_EXPENSE, Metric.CAPEX);

    public FundamentalsSnapshot parse(JsonNode root, String ticker, Instant retrievedAt) {
        JsonNode facts = root.path("facts");
        List<FinancialFact> out = new ArrayList<>();
        for (Map.Entry<Metric, List<Tag>> e : TAGS.entrySet()) {
            Metric metric = e.getKey();
            boolean firstTagOnly = FIRST_TAG_ONLY.contains(metric);
            boolean fallbackPerPeriod = FALLBACK_PER_PERIOD.contains(metric);
            List<FinancialFact> metricFacts = new ArrayList<>();
            Set<String> coveredPeriods = new HashSet<>();
            for (Tag tag : e.getValue()) {
                if (firstTagOnly && !metricFacts.isEmpty()) {
                    break;
                }
                List<FinancialFact> tagFacts = new ArrayList<>();
                JsonNode arr = facts.path(tag.taxonomy()).path(tag.name()).path("units").path(tag.unit());
                for (JsonNode n : arr) {
                    FinancialFact f = toFact(metric, n);
                    if (f != null && !(fallbackPerPeriod && coveredPeriods.contains(periodKey(f)))) {
                        tagFacts.add(f);
                    }
                }
                tagFacts.forEach(f -> coveredPeriods.add(periodKey(f)));
                metricFacts.addAll(tagFacts);
            }
            List<FinancialFact> deduped = dedupe(metricFacts);
            out.addAll(deduped);
            if (metric == Metric.EPS_DILUTED || metric == Metric.REVENUE || metric == Metric.NET_INCOME) {
                out.addAll(deriveQ4(deduped));
            }
        }
        LocalDate latestFiled = out.stream().map(FinancialFact::filed).filter(Objects::nonNull)
                .max(LocalDate::compareTo).orElse(null);
        DataSourceInfo src = new DataSourceInfo("SEC EDGAR XBRL companyfacts (CIK " + root.path("cik").asString("") + ")",
                retrievedAt, latestFiled, false, "As-reported XBRL facts; asOf = latest filing date");
        return new FundamentalsSnapshot(ticker.toUpperCase(), root.path("entityName").asString(null), out, src);
    }

    /** Parses {@code company_tickers.json} into ticker → zero-padded 10-digit CIK. */
    public Map<String, String> parseTickerMap(JsonNode root) {
        Map<String, String> map = new HashMap<>();
        for (JsonNode n : root.values()) {
            String t = n.path("ticker").asString(null);
            if (t != null && n.has("cik_str")) {
                map.put(t.toUpperCase(), String.format("%010d", n.path("cik_str").asLong()));
            }
        }
        return map;
    }

    private static FinancialFact toFact(Metric metric, JsonNode n) {
        LocalDate end = date(n.path("end"));
        LocalDate filed = date(n.path("filed"));
        if (end == null || filed == null || !n.has("val")) {
            return null;
        }
        LocalDate start = date(n.path("start"));
        PeriodType type;
        if (start == null) {
            type = PeriodType.INSTANT;
        } else {
            long days = ChronoUnit.DAYS.between(start, end);
            if (days >= 80 && days <= 100) {
                type = PeriodType.QUARTER;
            } else if (days >= 350 && days <= 380) {
                type = PeriodType.ANNUAL;
            } else {
                return null;
            }
        }
        Integer fy = n.has("fy") && !n.path("fy").isNull() ? n.path("fy").asInt() : null;
        return new FinancialFact(metric, type, start, end, fy, n.path("fp").asString(null), n.path("val").asDouble(),
                filed, n.path("form").asString(null), false);
    }

    private static LocalDate date(JsonNode n) {
        String s = n.asString(null);
        return s == null || s.isBlank() ? null : LocalDate.parse(s);
    }

    private static String periodKey(FinancialFact f) {
        return f.periodType() + "|" + f.periodStart() + "|" + f.periodEnd();
    }

    private static List<FinancialFact> dedupe(List<FinancialFact> facts) {
        Map<String, FinancialFact> byKey = new LinkedHashMap<>();
        facts.stream().sorted(Comparator.comparing(FinancialFact::filed)).forEach(f -> byKey.putIfAbsent(
                f.periodType() + "|" + f.periodStart() + "|" + f.periodEnd() + "|" + f.value(), f));
        return new ArrayList<>(byKey.values());
    }

    private static List<FinancialFact> deriveQ4(List<FinancialFact> facts) {
        List<FinancialFact> derived = new ArrayList<>();
        Map<LocalDate, FinancialFact> quarters = new HashMap<>();
        facts.stream().filter(f -> f.periodType() == PeriodType.QUARTER)
                .sorted(Comparator.comparing(FinancialFact::filed))
                .forEach(f -> quarters.put(f.periodEnd(), f));
        for (FinancialFact fy : facts) {
            if (fy.periodType() != PeriodType.ANNUAL || quarters.containsKey(fy.periodEnd())) {
                continue;
            }
            List<FinancialFact> inYear = quarters.values().stream()
                    .filter(q -> !q.periodStart().isBefore(fy.periodStart()) && q.periodEnd().isBefore(fy.periodEnd()))
                    .sorted(Comparator.comparing(FinancialFact::periodEnd)).toList();
            if (inYear.size() != 3) {
                continue;
            }
            double sum = inYear.stream().mapToDouble(FinancialFact::value).sum();
            LocalDate q4Start = inYear.get(2).periodEnd().plusDays(1);
            derived.add(new FinancialFact(fy.metric(), PeriodType.QUARTER, q4Start, fy.periodEnd(), fy.fiscalYear(),
                    "Q4", fy.value() - sum, fy.filed(), fy.form(), true));
        }
        return derived;
    }
}
