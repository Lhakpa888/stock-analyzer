package com.lhakpa.stock_analyzer11102026.thirteenf;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Parsing against real Berkshire Hathaway (CIK 1067983) EDGAR documents saved under test resources. */
class ThirteenFParserTest {

    static String fixture(String name) {
        try (InputStream in = ThirteenFParserTest.class.getResourceAsStream("/sec13f/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException | NullPointerException e) {
            throw new IllegalStateException("missing fixture " + name, e);
        }
    }

    final ThirteenFParser parser = new ThirteenFParser();

    @Test
    void submissionsListOnlyThirteenFFilingsWithPeriodAndFiledDate() {
        ThirteenFParser.Submissions s = parser.submissions(fixture("brk-submissions.json"));
        assertThat(s.name()).isEqualTo("BERKSHIRE HATHAWAY INC");
        assertThat(s.filings()).isNotEmpty()
                .allSatisfy(f -> assertThat(f.form()).isIn("13F-HR", "13F-HR/A"));
        ThirteenFParser.FilingRef latest = s.filings().get(0);
        assertThat(latest.accession()).isEqualTo("0001193125-26-463399");
        assertThat(latest.filingDate()).isEqualTo(LocalDate.of(2026, 11, 16));
        assertThat(latest.periodOfReport()).isEqualTo(LocalDate.of(2026, 9, 30));
    }

    @Test
    void indexFindsTheInformationTableDocument() {
        assertThat(parser.infoTableName(fixture("brk-2026q3-index.json"))).isEqualTo("60471.xml");
    }

    @Test
    void coverPageOfAnOriginalFiling() {
        ThirteenFParser.Cover c = parser.cover(fixture("brk-2026q3-primary.xml"));
        assertThat(c.periodOfReport()).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(c.amendment()).isFalse();
        assertThat(c.amendmentType()).isNull();
    }

    @Test
    void coverPageOfANewHoldingsAmendment() {
        ThirteenFParser.Cover c = parser.cover(fixture("brk-2025q1-amend-primary.xml"));
        assertThat(c.periodOfReport()).isEqualTo(LocalDate.of(2025, 3, 31));
        assertThat(c.amendment()).isTrue();
        assertThat(c.amendmentType()).isEqualTo(ThirteenFParser.NEW_HOLDINGS);
    }

    @Test
    @DisplayName("rows for the same CUSIP are summed (Berkshire reports Apple in 12 rows)")
    void duplicateRowsAreAggregatedPerCusip() {
        List<ThirteenFParser.Holding> rows = parser.holdings(fixture("brk-2026q3-infotable.xml"),
                LocalDate.of(2026, 11, 16));
        assertThat(rows).hasSize(30); // 89 rows → 30 distinct CUSIPs
        assertThat(rows).extracting(ThirteenFParser.Holding::cusip).doesNotHaveDuplicates();
        ThirteenFParser.Holding apple = rows.stream().filter(h -> h.cusip().equals("037833100")).findFirst()
                .orElseThrow();
        assertThat(apple.issuer()).isEqualTo("APPLE INC");
        assertThat(apple.shares()).isPositive();
        long fileTotal = rows.stream().mapToLong(ThirteenFParser.Holding::valueUsd).sum();
        assertThat(fileTotal).isEqualTo(304_196_581_325L); // equals the cover page's tableValueTotal (dollars)
    }

    @Test
    @DisplayName("filings before 2023-01-03 reported value in thousands; it is converted to dollars")
    void legacyThousandsAreConvertedToDollars() {
        List<ThirteenFParser.Holding> rows = parser.holdings(fixture("brk-2022q3-infotable.xml"),
                LocalDate.of(2022, 11, 14));
        long total = rows.stream().mapToLong(ThirteenFParser.Holding::valueUsd).sum();
        assertThat(total).isEqualTo(296_096_640_000L); // cover total 296,096,640 (thousands)
    }

    @Test
    void optionRowsAndPrincipalAmountsAreExcluded() {
        String xml = """
                <informationTable xmlns="http://www.sec.gov/edgar/document/thirteenf/informationtable">
                  <infoTable><nameOfIssuer>ACME</nameOfIssuer><titleOfClass>COM</titleOfClass><cusip>000000AA1</cusip>
                    <value>1000</value><shrsOrPrnAmt><sshPrnamt>10</sshPrnamt><sshPrnamtType>SH</sshPrnamtType></shrsOrPrnAmt></infoTable>
                  <infoTable><nameOfIssuer>ACME</nameOfIssuer><titleOfClass>CALL</titleOfClass><cusip>000000AA1</cusip>
                    <value>500</value><shrsOrPrnAmt><sshPrnamt>5</sshPrnamt><sshPrnamtType>SH</sshPrnamtType></shrsOrPrnAmt>
                    <putCall>Call</putCall></infoTable>
                  <infoTable><nameOfIssuer>ACME NOTE</nameOfIssuer><titleOfClass>NOTE</titleOfClass><cusip>000000AB9</cusip>
                    <value>900</value><shrsOrPrnAmt><sshPrnamt>900</sshPrnamt><sshPrnamtType>PRN</sshPrnamtType></shrsOrPrnAmt></infoTable>
                </informationTable>""";
        List<ThirteenFParser.Holding> rows = parser.holdings(xml, LocalDate.of(2026, 1, 1));
        assertThat(rows).singleElement().satisfies(h -> {
            assertThat(h.cusip()).isEqualTo("000000AA1");
            assertThat(h.shares()).isEqualTo(10);
            assertThat(h.valueUsd()).isEqualTo(1000);
        });
    }

    @Test
    void externalEntitiesAreRejected() {
        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]>
                <informationTable><infoTable><nameOfIssuer>&e;</nameOfIssuer></infoTable></informationTable>""";
        assertThatThrownBy(() -> parser.holdings(xxe, LocalDate.of(2026, 1, 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
