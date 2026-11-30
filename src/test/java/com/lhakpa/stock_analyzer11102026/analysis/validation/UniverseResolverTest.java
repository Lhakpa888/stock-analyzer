package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore;
import com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class UniverseResolverTest {

    JdbcTemplate jdbc;
    PriceBarStore store;
    UniverseResolver resolver;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:ur-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = new JdbcTemplate(ds);
        store = new PriceBarStore(jdbc);
        resolver = new UniverseResolver(new UniverseCatalog(new SymbolMasterStore(jdbc)), store);
    }

    private static List<PriceBar> bars(int n) {
        List<PriceBar> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(new PriceBar(LocalDate.of(2024, 1, 1).plusDays(i),
                    100, 101, 99, 100.5, 1_000));
        }
        return out;
    }

    @Test
    void storedUniverseAccountsForCoverage() {
        store.insert("FULL", bars(200), "test", "iex", Instant.EPOCH);
        store.insert("SHORT", bars(50), "test", "iex", Instant.EPOCH);
        var res = resolver.resolve(UniverseResolver.STORED, null,
                UniverseResolver.MIN_BARS_PATTERN, null, null);
        assertEquals(2, res.coverage().totalSymbols());
        assertEquals(2, res.coverage().withData());
        assertEquals(1, res.coverage().sufficientLookback());
        assertEquals(List.of("FULL"), res.eligible());
        assertTrue(res.exclusions().get("SHORT").contains("insufficient"));
        assertEquals(LocalDate.of(2024, 1, 1), res.coverage().dataFrom());
    }

    @Test
    void customUniverseDedupesAndSorts() {
        store.insert("BBB", bars(200), "test", "iex", Instant.EPOCH);
        store.insert("AAA", bars(200), "test", "iex", Instant.EPOCH);
        var res = resolver.resolve(UniverseResolver.CUSTOM, List.of("BBB", "AAA", "BBB"),
                100, null, null);
        assertEquals(List.of("AAA", "BBB"), res.eligible());
        assertEquals(2, res.coverage().totalSymbols()); // deduplicated members
    }

    @Test
    void indexUniverseUsesConstituents() {
        jdbc.update("INSERT INTO index_constituent (index_name, symbol, first_seen, source) "
                + "VALUES ('SP500','AAA','2024-01-01','test')");
        jdbc.update("INSERT INTO index_constituent (index_name, symbol, first_seen, source) "
                + "VALUES ('SP500','NODATA','2024-01-01','test')");
        store.insert("AAA", bars(200), "test", "iex", Instant.EPOCH);
        var res = resolver.resolve("SP500", null, 100, null, null);
        assertEquals(List.of("AAA"), res.eligible());
        assertTrue(res.exclusions().get("NODATA").contains("no stored bars"));
        assertEquals(1, res.coverage().excluded());
        assertFalse(res.coverage().exclusionReasons().isEmpty());
    }

    @Test
    void rangeExcludesSymbolsOutsideWindow() {
        store.insert("OLD", bars(50), "test", "iex", Instant.EPOCH); // ends 2024-02-19
        var res = resolver.resolve(UniverseResolver.STORED, null, 10,
                LocalDate.of(2025, 1, 1), null);
        assertTrue(res.eligible().isEmpty());
        assertTrue(res.exclusions().get("OLD").contains("no bars in requested range"));
    }

    @Test
    void unknownUniverseRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> resolver.resolve("NOT_A_UNIVERSE", null, 100, null, null));
    }
}
