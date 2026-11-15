package com.lhakpa.stock_analyzer11102026.universe;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class UniverseCatalogTest {

    @Autowired
    JdbcTemplate jdbc;
    SymbolMasterStore store;
    UniverseCatalog catalog;

    @BeforeEach
    void setUp() {
        store = new SymbolMasterStore(jdbc);
        catalog = new UniverseCatalog(store);
        jdbc.update("DELETE FROM index_constituent");
        jdbc.update("DELETE FROM symbol_master");
        jdbc.update("DELETE FROM universe_refresh");
    }

    private void seed() {
        store.upsertAll(List.of(
                new SymbolMaster("AAPL", "Apple", SymbolMaster.AssetType.STOCK, "Q", "Q", true, "test", Instant.EPOCH),
                new SymbolMaster("NVDA", "Nvidia", SymbolMaster.AssetType.STOCK, "Q", "Q", true, "test", Instant.EPOCH),
                new SymbolMaster("JPM", "JPMorgan", SymbolMaster.AssetType.STOCK, "N", "G", true, "test", Instant.EPOCH),
                new SymbolMaster("QQQ", "Nasdaq-100 ETF", SymbolMaster.AssetType.ETF, "Q", "Q", true, "test", Instant.EPOCH),
                new SymbolMaster("SPY", "S&P 500 ETF", SymbolMaster.AssetType.ETF, "P", " ", true, "test", Instant.EPOCH),
                new SymbolMaster("DEAD", "Delisted", SymbolMaster.AssetType.STOCK, "Q", "Q", false, "test", Instant.EPOCH)));
        store.reconcileConstituents("SP500", List.of("AAPL", "JPM"), LocalDate.of(2026, 11, 14), "test");
        store.reconcileConstituents("NASDAQ100", List.of("AAPL", "NVDA", "QQQ"), LocalDate.of(2026, 11, 14), "test");
    }

    @Test
    void indexUniverseReturnsActiveConstituents() {
        seed();
        assertThat(catalog.symbols("SP500")).containsExactly("AAPL", "JPM");
        assertThat(catalog.symbols("NASDAQ100")).containsExactly("AAPL", "NVDA", "QQQ");
    }

    @Test
    void removedConstituentLeavesUniverse() {
        seed();
        store.reconcileConstituents("SP500", List.of("AAPL"), LocalDate.of(2026, 11, 15), "test");
        assertThat(catalog.symbols("SP500")).containsExactly("AAPL");
    }

    @Test
    void nasdaqAllIsStocksOnlyAndExcludesInactive() {
        seed();
        assertThat(catalog.symbols("NASDAQ_ALL")).containsExactly("AAPL", "NVDA");
        assertThat(catalog.symbols("NASDAQ_ALL")).doesNotContain("DEAD", "QQQ");
    }

    @Test
    void etfUniverseAcrossAllExchanges() {
        seed();
        assertThat(catalog.symbols("ETFS")).containsExactly("QQQ", "SPY");
        assertThat(catalog.symbols("NASDAQ_ETFS")).containsExactly("QQQ");
    }

    @Test
    void allUniverseDeduplicates() {
        seed();
        assertThat(catalog.symbols("ALL")).containsExactly("AAPL", "JPM", "NVDA", "QQQ", "SPY");
    }

    @Test
    void unknownUniverseRejected() {
        assertThatThrownBy(() -> catalog.symbols("NOPE")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void countsMatchSymbols() {
        seed();
        for (String u : UniverseCatalog.STORED) {
            assertThat(catalog.count(u)).isEqualTo(catalog.symbols(u).size());
        }
    }

    @Test
    void refreshLogRecordsFreshness() {
        store.logRefresh("test-src", 42, "ok", Instant.EPOCH, Instant.EPOCH.plusSeconds(5));
        assertThat(store.lastRefresh("test-src")).isEqualTo(Instant.EPOCH.plusSeconds(5));
    }
}
