package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.FilingRef;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.Holding;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ThirteenFStoreTest {

    static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    ThirteenFStore store;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:13f-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        store = new ThirteenFStore(new JdbcTemplate(ds));
    }

    @Test
    void seedListIsPresentAndEditable() {
        assertThat(store.managers()).hasSize(14)
                .anySatisfy(m -> assertThat(m.cik()).isEqualTo("0001067983"))
                .allSatisfy(m -> assertThat(m.active()).isTrue());
        store.addManager("0000000001", "Test Capital", NOW);
        assertThatThrownBy(() -> store.addManager("0000000001", "Again", NOW)).isInstanceOf(DuplicateKeyException.class);
        assertThat(store.removeManager("0000000001")).isTrue();
        assertThat(store.removeManager("0000000001")).isFalse();
    }

    @Test
    void loadStatusIsRecorded() {
        store.markError("0001067983", "SEC down", NOW);
        assertThat(store.manager("0001067983").orElseThrow().lastError()).isEqualTo("SEC down");
        store.markLoaded("0001067983", NOW);
        var m = store.manager("0001067983").orElseThrow();
        assertThat(m.lastLoadedAt()).isEqualTo(NOW);
        assertThat(m.lastError()).isNull();
    }

    @Test
    void filingsRoundTripWithTheirHoldings() {
        var ref = new FilingRef("0000000000-26-000001", "13F-HR", LocalDate.of(2026, 11, 14), LocalDate.of(2026, 9, 30));
        store.saveFiling("0001067983", ref, null, List.of(new Holding("037833100", "APPLE INC", "COM", 10, 2000),
                new Holding("084670702", "BERKSHIRE HATHAWAY INC DEL", "CL B NEW", 5, 1000)), NOW);
        assertThat(store.accessions("0001067983")).containsExactly("0000000000-26-000001");

        var filings = store.filings("0001067983");
        assertThat(filings).singleElement().satisfies(f -> {
            assertThat(f.periodOfReport()).isEqualTo(LocalDate.of(2026, 9, 30));
            assertThat(f.filingDate()).isEqualTo(LocalDate.of(2026, 11, 14));
            assertThat(f.amendmentType()).isNull();
            assertThat(f.holdings()).extracting(Holding::cusip).containsExactlyInAnyOrder("037833100", "084670702");
        });
    }

    @Test
    void savingTheSameAccessionAgainReplacesPartialRows() {
        var ref = new FilingRef("0000000000-26-000001", "13F-HR", LocalDate.of(2026, 11, 14), LocalDate.of(2026, 9, 30));
        store.saveFiling("0001067983", ref, null, List.of(new Holding("037833100", "APPLE INC", "COM", 10, 2000)), NOW);
        store.saveFiling("0001067983", ref, null, List.of(new Holding("037833100", "APPLE INC", "COM", 11, 2200)), NOW);
        assertThat(store.filings("0001067983").get(0).holdings()).singleElement()
                .satisfies(h -> assertThat(h.shares()).isEqualTo(11));
    }

    @Test
    void cusipLookupQueueAndTickerMapping() {
        var ref = new FilingRef("0000000000-26-000001", "13F-HR", LocalDate.of(2026, 11, 14), LocalDate.of(2026, 9, 30));
        store.saveFiling("0001067983", ref, null, List.of(new Holding("037833100", "APPLE INC", "COM", 10, 2000),
                new Holding("999999999", "MYSTERY", "COM", 1, 1)), NOW);
        assertThat(store.cusipsNeedingLookup(NOW.minusSeconds(3600))).containsExactlyInAnyOrder("037833100", "999999999");

        store.saveMappings(List.of(new CusipMapper.Mapping("037833100", "AAPL", "APPLE INC", "US", "Common Stock"),
                new CusipMapper.Mapping("999999999", null, null, null, null)), NOW);
        assertThat(store.cusipsNeedingLookup(NOW.minusSeconds(3600))).isEmpty();
        // not-found entries come back for another try once they are older than the retry cutoff
        assertThat(store.cusipsNeedingLookup(NOW.plusSeconds(1))).containsExactly("999999999");
        assertThat(store.cusipsForTicker("aapl")).containsExactly("037833100");
        assertThat(store.tickers(List.of("037833100", "999999999"))).containsOnlyKeys("037833100");
    }
}
