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
