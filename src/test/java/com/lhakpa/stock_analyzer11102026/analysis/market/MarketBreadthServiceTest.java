package com.lhakpa.stock_analyzer11102026.analysis.market;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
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

import static org.assertj.core.api.Assertions.assertThat;

class MarketBreadthServiceTest {

    static final LocalDate START = LocalDate.of(2025, 1, 1);
    PriceBarStore store;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:breadth-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        store = new PriceBarStore(new JdbcTemplate(ds));
    }

    void put(String symbol, int days, double start, double step) {
        List<PriceBar> bars = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            double c = start + i * step;
            bars.add(new PriceBar(START.plusDays(i), c, c, c, c, 1_000));
        }
        store.insert(symbol, bars, "test", "iex", Instant.EPOCH);
    }

    @Test
    void computesBreadthOverStoredStocksExcludingBenchmarks() {
        put("AAA", 300, 10, 1);
        put("BBB", 300, 400, -1);
        put("SPY", 300, 100, 1);

        MarketBreadth b = new MarketBreadthService(store, List.of("spy"), new MarketBreadthCalculator())
                .breadth(null);

        assertThat(b.asOf()).isEqualTo(START.plusDays(299));
        assertThat(b.universeSize()).isEqualTo(2);
        assertThat(b.measured()).isEqualTo(2);
        assertThat(b.advancers()).isEqualTo(1);
        assertThat(b.decliners()).isEqualTo(1);
        assertThat(b.sma200Eligible()).isEqualTo(2);
        assertThat(b.pctAboveSma200()).isEqualTo(50.0);
        assertThat(b.universeLabel()).contains("stored").contains("not S&P 500");
    }

    @Test
    void asOfInThePastUsesOnlyBarsUpToThatDate() {
        put("AAA", 300, 10, 1);

        MarketBreadth b = new MarketBreadthService(store, List.of(), new MarketBreadthCalculator())
                .breadth(START.plusDays(100));

        assertThat(b.asOf()).isEqualTo(START.plusDays(100));
        assertThat(b.measured()).isEqualTo(1);
        assertThat(b.sma200Eligible()).isZero();
        assertThat(b.sma50Eligible()).isEqualTo(1);
    }

    @Test
    void emptyStoreYieldsEmptyBreadthWithExplanation() {
        MarketBreadth b = new MarketBreadthService(store, List.of(), new MarketBreadthCalculator()).breadth(null);

        assertThat(b.measured()).isZero();
        assertThat(b.notes()).anyMatch(n -> n.contains("No stored price history"));
    }
}
