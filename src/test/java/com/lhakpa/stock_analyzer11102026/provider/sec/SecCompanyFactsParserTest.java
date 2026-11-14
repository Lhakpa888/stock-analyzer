package com.lhakpa.stock_analyzer11102026.provider.sec;

import com.lhakpa.stock_analyzer11102026.domain.FinancialFact;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class SecCompanyFactsParserTest {

    static FundamentalsSnapshot parseSample() throws Exception {
        try (InputStream in = SecCompanyFactsParserTest.class.getResourceAsStream("/sec/companyfacts-sample.json")) {
            return new SecCompanyFactsParser().parse(JsonMapper.builder().build().readTree(in), "SMPL", Instant.EPOCH);
        }
    }

    static String fact(String end, String start, double val, String filed) {
        return "{\"end\":\"" + end + "\"," + (start == null ? "" : "\"start\":\"" + start + "\",")
                + "\"val\":" + val + ",\"filed\":\"" + filed + "\",\"form\":\"10-K\",\"fy\":2025,\"fp\":\"FY\"}";
    }

    static String tag(String name, String unit, String... facts) {
        return "\"" + name + "\":{\"units\":{\"" + unit + "\":[" + String.join(",", facts) + "]}}";
    }

    @Test
    void parsesFinancialHealthTagsAndPrefersFirstAvailableDebtTag() throws Exception {
        String bs = "2025-12-31", filed = "2026-02-15", start = "2025-01-01";
        String json = "{\"cik\":1,\"entityName\":\"Health Co\",\"facts\":{\"us-gaap\":{"
                + String.join(",",
                tag("Assets", "USD", fact(bs, null, 200, filed)),
                tag("AssetsCurrent", "USD", fact(bs, null, 80, filed)),
                tag("LiabilitiesCurrent", "USD", fact(bs, null, 40, filed)),
                tag("CashAndCashEquivalentsAtCarryingValue", "USD", fact(bs, null, 20, filed)),
                tag("LongTermDebt", "USD", fact(bs, null, 30, filed)),
                tag("LongTermDebtNoncurrent", "USD", fact(bs, null, 25, filed)),
                tag("GrossProfit", "USD", fact(bs, start, 250, filed)),
                tag("OperatingIncomeLoss", "USD", fact(bs, start, 125, filed)),
                tag("InterestExpense", "USD", fact(bs, start, 5, filed)),
                tag("NetCashProvidedByUsedInOperatingActivities", "USD", fact(bs, start, 110, filed)),
                tag("PaymentsToAcquirePropertyPlantAndEquipment", "USD", fact(bs, start, 20, filed)))
                + "}}}";

        FundamentalsSnapshot s = new SecCompanyFactsParser()
                .parse(JsonMapper.builder().build().readTree(json), "hlth", Instant.EPOCH);

        assertThat(s.latestInstant(Metric.TOTAL_ASSETS).orElseThrow().value()).isEqualTo(200);
        assertThat(s.latestInstant(Metric.CURRENT_ASSETS).orElseThrow().value()).isEqualTo(80);
        assertThat(s.latestInstant(Metric.CURRENT_LIABILITIES).orElseThrow().value()).isEqualTo(40);
        assertThat(s.latestInstant(Metric.CASH).orElseThrow().value()).isEqualTo(20);
        assertThat(s.instants(Metric.LONG_TERM_DEBT)).extracting(FinancialFact::value).containsExactly(30.0);
        assertThat(s.annual(Metric.GROSS_PROFIT)).extracting(FinancialFact::value).containsExactly(250.0);
        assertThat(s.annual(Metric.OPERATING_INCOME)).extracting(FinancialFact::value).containsExactly(125.0);
        assertThat(s.annual(Metric.INTEREST_EXPENSE)).extracting(FinancialFact::value).containsExactly(5.0);
        assertThat(s.annual(Metric.OPERATING_CASH_FLOW)).extracting(FinancialFact::value).containsExactly(110.0);
        assertThat(s.annual(Metric.CAPEX)).extracting(FinancialFact::value).containsExactly(20.0);
        assertThat(s.annual(Metric.OPERATING_CASH_FLOW).get(0).filed()).isEqualTo(LocalDate.parse(filed));
    }

    @Test
    void fallbackTagFillsOnlyPeriodsMissingFromThePreferredTag() throws Exception {
        String json = "{\"cik\":1,\"facts\":{\"us-gaap\":{" + String.join(",",
                tag("PaymentsToAcquirePropertyPlantAndEquipment", "USD",
                        fact("2012-01-29", "2011-01-31", 100, "2012-03-13"),
                        fact("2025-01-26", "2024-01-29", 3000, "2025-02-26")),
                tag("PaymentsToAcquireProductiveAssets", "USD",
                        fact("2025-01-26", "2024-01-29", 3200, "2025-02-26"),
                        fact("2026-01-25", "2025-01-27", 6000, "2026-02-25")))
                + "}}}";

        FundamentalsSnapshot s = new SecCompanyFactsParser()
                .parse(JsonMapper.builder().build().readTree(json), "X", Instant.EPOCH);

        assertThat(s.annual(Metric.CAPEX)).extracting(FinancialFact::value).containsExactly(100.0, 3000.0, 6000.0);
    }

    @Test
    void parsesQuarterlyEpsAndIgnoresYearToDateDurations() throws Exception {
        List<FinancialFact> q = parseSample().quarterly(Metric.EPS_DILUTED);
        assertThat(q).extracting(FinancialFact::periodEnd).containsExactly(
                LocalDate.parse("2025-03-31"), LocalDate.parse("2025-06-30"), LocalDate.parse("2025-09-30"),
                LocalDate.parse("2025-12-31"), LocalDate.parse("2026-03-31"));
    }

    @Test
    void derivesFourthQuarterFromAnnualMinusThreeQuartersAndFlagsIt() throws Exception {
        FinancialFact q4 = parseSample().quarterly(Metric.EPS_DILUTED).get(3);
        assertThat(q4.value()).isCloseTo(1.30, within(1e-9));
        assertThat(q4.derived()).isTrue();
        assertThat(q4.filed()).isEqualTo(LocalDate.parse("2026-02-15"));
    }

    @Test
    void duplicateFilingOfSameValueKeepsOriginalFilingDate() throws Exception {
        FundamentalsSnapshot s = parseSample();
        long q1Facts = s.facts().stream()
                .filter(f -> f.metric() == Metric.EPS_DILUTED && f.periodEnd().equals(LocalDate.parse("2025-03-31")))
                .count();
        assertThat(q1Facts).isEqualTo(1);
        assertThat(s.quarterly(Metric.EPS_DILUTED).get(0).filed()).isEqualTo(LocalDate.parse("2025-05-01"));
    }

    @Test
    void mergesRevenueAcrossXbrlTags() throws Exception {
        assertThat(parseSample().quarterly(Metric.REVENUE)).extracting(FinancialFact::value).containsExactly(100.0, 130.0);
    }

    @Test
    void parsesAnnualInstantAndDeiFacts() throws Exception {
        FundamentalsSnapshot s = parseSample();
        assertThat(s.companyName()).isEqualTo("Sample Corp");
        assertThat(s.annual(Metric.NET_INCOME)).hasSize(2);
        assertThat(s.annual(Metric.EPS_DILUTED)).extracting(FinancialFact::value).containsExactly(4.60);
        assertThat(s.latestInstant(Metric.STOCKHOLDERS_EQUITY)).get().extracting(FinancialFact::value).isEqualTo(2000.0);
        assertThat(s.latestInstant(Metric.SHARES_OUTSTANDING)).get().extracting(FinancialFact::value).isEqualTo(1.0e8);
        assertThat(s.source().source()).contains("SEC EDGAR");
        assertThat(s.source().synthetic()).isFalse();
    }

    @Test
    void parsesTickerMap() {
        var root = JsonMapper.builder().build().readTree(
                "{\"0\":{\"cik_str\":320193,\"ticker\":\"AAPL\",\"title\":\"Apple Inc.\"}}");
        assertThat(new SecCompanyFactsParser().parseTickerMap(root)).containsEntry("AAPL", "0000320193");
    }
}
