package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary.Change;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.FilingRef;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.Holding;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SecThirteenFProviderTest {

    static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    static final String A = "0000000001";
    static final String B = "0000000002";

    ThirteenFStore store;
    SecThirteenFProvider provider;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:13fp-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.update("DELETE FROM institutional_manager");
        store = new ThirteenFStore(jdbc);
        provider = new SecThirteenFProvider(store);
        store.addManager(A, "Alpha Capital", NOW);
        store.addManager(B, "Beta Partners", NOW);
    }

    void filing(String cik, String acc, LocalDate period, LocalDate filed, Holding... rows) {
        store.saveFiling(cik, new FilingRef(acc, "13F-HR", filed, period), null, List.of(rows), NOW);
    }

    static Holding h(String cusip, long shares, long value) {
        return new Holding(cusip, cusip, "COM", shares, value);
    }

    void loadedBoth() {
        Q2Q3(A, "a", h("037833100", 100, 1000), h("037833100", 150, 1500), h("OTHER0001", 1, 500));
        Q2Q3(B, "b", h("037833100", 80, 800), null, h("OTHER0001", 1, 100));
        store.markLoaded(A, NOW);
        store.markLoaded(B, NOW);
        store.saveMappings(List.of(new CusipMapper.Mapping("037833100", "AAPL", "APPLE INC", "US", "Common Stock"),
                new CusipMapper.Mapping("OTHER0001", "ZZZ", "OTHER", "US", "Common Stock")), NOW);
    }

    /** Q2 holds {@code q2} + other; Q3 holds {@code q3} (if any) + other. */
    void Q2Q3(String cik, String prefix, Holding q2, Holding q3, Holding other) {
        filing(cik, prefix + "-q2", LocalDate.of(2026, 6, 30), LocalDate.of(2026, 8, 14), q2, other);
        if (q3 == null) {
            filing(cik, prefix + "-q3", LocalDate.of(2026, 9, 30), LocalDate.of(2026, 11, 14), other);
        } else {
            filing(cik, prefix + "-q3", LocalDate.of(2026, 9, 30), LocalDate.of(2026, 11, 14), q3, other);
        }
    }

    @Test
    void noManagerLoadedYetMeansNoData() {
        assertThat(provider.holdings("AAPL")).isEmpty();
    }

    @Test
    @DisplayName("each loaded manager's latest quarter versus the previous one, with weights")
    void holdersWithChanges() {
        loadedBoth();
        HoldingsSummary s = provider.holdings("aapl").orElseThrow();

        assertThat(s.ticker()).isEqualTo("AAPL");
        assertThat(s.periodOfReport()).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(s.latestFilingDate()).isEqualTo(LocalDate.of(2026, 11, 14));
        assertThat(s.positions()).hasSize(2);
        HoldingsSummary.Position alpha = s.positions().stream().filter(p -> p.managerCik().equals(A)).findFirst()
                .orElseThrow();
        assertThat(alpha.managerName()).isEqualTo("Alpha Capital");
        assertThat(alpha.sharesReported()).isEqualTo(150);
        assertThat(alpha.change()).isEqualTo(Change.INCREASED);
        assertThat(alpha.sharesChangePct()).isEqualTo(50.0);
        assertThat(alpha.portfolioWeightPct()).isEqualTo(75.0); // 1500 of 2000
        HoldingsSummary.Position beta = s.positions().stream().filter(p -> p.managerCik().equals(B)).findFirst()
                .orElseThrow();
        assertThat(beta.change()).isEqualTo(Change.SOLD_OUT);
        assertThat(s.currentHolders()).isEqualTo(1);
    }

    @Test
    @DisplayName("loaded data where no tracked manager holds the stock is an empty answer, not missing data")
    void notHeldByAnyTrackedManager() {
        loadedBoth();
        HoldingsSummary s = provider.holdings("MSFT").orElseThrow();
        assertThat(s.positions()).isEmpty();
        assertThat(s.latestFilingDate()).isEqualTo(LocalDate.of(2026, 11, 14));
        assertThat(s.visibleAsOf(LocalDate.of(2026, 11, 20))).isNotNull();
    }

    @Test
    void inactiveOrNeverLoadedManagersAreIgnored() {
        loadedBoth();
        store.addManager("0000000003", "Gamma (never loaded)", NOW);
        assertThat(provider.holdings("AAPL").orElseThrow().positions())
                .extracting(HoldingsSummary.Position::managerCik).containsExactlyInAnyOrder(A, B);
    }

    @Test
    void cachedViewsRefreshAfterInvalidate() {
        loadedBoth();
        assertThat(provider.holdings("AAPL").orElseThrow().positions()).hasSize(2);
        store.removeManager(B);
        provider.invalidate();
        assertThat(provider.holdings("AAPL").orElseThrow().positions()).hasSize(1);
    }

    @Test
    void managerListShowsLatestQuarterAndHoldingCount() {
        loadedBoth();
        store.addManager("0000000003", "Gamma (never loaded)", NOW);
        var list = provider.managers();
        assertThat(list).extracting(SecThirteenFProvider.ManagerSnapshot::cik).containsExactly(A, B, "0000000003");
        var alpha = list.get(0);
        assertThat(alpha.latestPeriod()).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(alpha.latestFiling()).isEqualTo(LocalDate.of(2026, 11, 14));
        assertThat(alpha.holdings()).isEqualTo(2);
        assertThat(list.get(2).latestPeriod()).isNull();
    }

    @Test
    void oneManagersHoldingsWithTickersLargestFirstAndSoldOutLast() {
        loadedBoth();
        var rows = provider.managerHoldings(B);
        assertThat(rows).extracting(SecThirteenFProvider.HoldingRow::ticker).containsExactly("ZZZ", "AAPL");
        assertThat(rows.get(1).change()).isEqualTo(Change.SOLD_OUT);
        assertThat(rows.get(0).weightPct()).isEqualTo(100.0);
        assertThat(provider.managerHoldings("0000000009")).isEmpty();
    }
}
