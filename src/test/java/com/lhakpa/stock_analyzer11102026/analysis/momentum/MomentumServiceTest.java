package com.lhakpa.stock_analyzer11102026.analysis.momentum;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MomentumServiceTest {

    final JdbcTemplate jdbc = h2();
    final PriceBarStore store = new PriceBarStore(jdbc);

    static JdbcTemplate h2() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:mom-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        return new JdbcTemplate(ds);
    }

    void store(String symbol, int sessions, double price) {
        List<PriceBar> bars = new MomentumBacktestTest.Prices(sessions).flat(symbol, price).bars(symbol, null);
        store.insert(symbol, bars, "test", "iex", Instant.now());
    }

    void master(String symbol, String type) {
        jdbc.update("INSERT INTO symbol_master (symbol, asset_type, source, updated_at) "
                + "VALUES (?, ?, 'test', CURRENT_TIMESTAMP)", symbol, type);
    }

    @Test
    void ranksCommonStocksOnlyAndNeverTheBenchmarkOrEtfs() {
        store("SPY", 300, 100);
        store("QQQ", 300, 100);
        store("XLK", 300, 50);
        store("AAA", 300, 20);
        store("NEW", 300, 30);   // not in the symbol master: kept
        master("XLK", "ETF");
        master("AAA", "STOCK");

        MomentumBacktest.Ranking top = new MomentumService(store, jdbc, List.of("SPY", "QQQ"), 3).top();

        assertThat(top.top()).extracting(MomentumBacktest.Ranked::symbol).containsExactly("AAA", "NEW");
        assertThat(top.date()).isEqualTo(MomentumBacktestTest.sessions(300).get(299));
    }

    @Test
    void historyShowsHowManyMonthsCanBeTestedAndThatALongerLookbackDoesNotRefill() {
        store("SPY", 300, 100);
        store("AAA", 300, 20);

        MomentumService.History h = new MomentumService(store, jdbc, List.of("SPY"), 3).history();

        assertThat(h.benchmarkSessions()).isEqualTo(300);
        assertThat(h.stocks()).isEqualTo(1);
        assertThat(h.stocksWithFullHistory()).isEqualTo(1);
        assertThat(h.testableMonths()).isEqualTo(1);
        assertThat(h.lookbackYearsSetting()).isEqualTo(3);
        assertThat(h.notes()).anyMatch(n -> n.contains("does not refill symbols already stored"));
    }

    @Test
    void anEmptyStoreIsTooEarlyToTell() {
        MomentumService.Result r = new MomentumService(store, jdbc, List.of("SPY"), 3).backtest();

        assertThat(r.report().verdict()).isEqualTo(MomentumBacktest.TOO_EARLY);
        assertThat(r.report().versions()).isEmpty();
        assertThat(r.history().testableMonths()).isZero();
    }

    @Test
    void theBookVersionRunsOnStoredCommonStocksAndCountsTestableRebalances() {
        store("SPY", 330, 100);
        store("XLK", 330, 50);
        store("AAA", 330, 20);
        master("XLK", "ETF");

        MomentumService service = new MomentumService(store, jdbc, List.of("SPY"), 3);
        MomentumService.BookResult r = service.bookBacktest();
        MomentumBacktest.BookRanking top = service.bookTop();

        // 330 weekday sessions from 2025-01-01: one book ranking day (Feb 27, 2026) after 252 sessions, so none to test
        assertThat(r.testableRebalances()).isZero();
        assertThat(r.report().versions()).isEmpty();
        assertThat(r.report().notes().get(0)).startsWith("Not enough price history");
        assertThat(top.eligible()).isEqualTo(1);
        assertThat(top.held().size() + top.removed().size()).isEqualTo(1);
        assertThat(top.removed()).allSatisfy(c -> assertThat(c.symbol()).isEqualTo("AAA"));
    }
}
