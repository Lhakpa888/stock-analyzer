package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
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
import java.util.Map;
import java.util.UUID;

import static com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestEngineTest.bar;
import static com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestEngineTest.flat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BacktestServiceTest {

    PriceBarStore store;
    BacktestService service;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:bt-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        store = new PriceBarStore(new JdbcTemplate(ds));
        service = new BacktestService(store, List.of("SPY", "QQQ"), new ScoringProperties());
    }

    void putBreakoutSeries(String symbol) {
        List<PriceBar> bars = flat(220);
        bars.add(bar(bars, 101, 106, 100.5, 105, 3_000_000));
        bars.add(bar(bars, 105.5, 110, 104, 108, 1_500_000));
        store.insert(symbol, bars, "test", "iex", Instant.EPOCH);
    }

    @Test
    void runsBreakoutOverStoredSymbols() {
        putBreakoutSeries("AAA");
        putBreakoutSeries("SPY"); // benchmark is excluded from default universe

        BacktestService.Report rep = service.run(List.of(), "breakout", null, null);

        assertThat(rep.results()).hasSize(1);
        assertThat(rep.results().get(0).symbol()).isEqualTo("AAA");
        assertThat(rep.results().get(0).trades()).hasSize(1);
        assertThat(rep.aggregate().symbolsTested()).isEqualTo(1);
        assertThat(rep.aggregate().totalTrades()).isEqualTo(1);
        assertThat(rep.skipped()).isEmpty();
    }

    @Test
    void symbolsWithInsufficientHistoryAreSkippedWithReason() {
        store.insert("SHORT", flat(10), "test", "iex", Instant.EPOCH);
        putBreakoutSeries("AAA");

        BacktestService.Report rep = service.run(List.of("SHORT", "AAA"), "breakout", null, null);

        assertThat(rep.results()).hasSize(1);
        assertThat(rep.skipped()).hasSize(1);
        assertThat(rep.skipped().get(0).reason()).contains("bars");
    }

    @Test
    void warmupComesFromBarsBeforeTheRequestedStartSoTheWholeWindowIsEvaluated() {
        List<PriceBar> bars = flat(400);
        LocalDate from = bars.get(300).date(); // only 100 flat bars inside the window, warmup needs 201
        bars.add(bar(bars, 101, 106, 100.5, 105, 3_000_000)); // breakout signal inside the window
        bars.add(bar(bars, 105.5, 110, 104, 108, 1_500_000));
        store.insert("AAA", bars, "test", "iex", Instant.EPOCH);

        BacktestService.Report rep = service.run(List.of("AAA"), "breakout", from, null);

        assertThat(rep.skipped()).isEmpty();
        assertThat(rep.results()).hasSize(1);
        assertThat(rep.results().get(0).trades()).hasSize(1);
        assertThat(rep.results().get(0).trades().get(0).entryDate()).isAfter(from);
    }

    @Test
    void unknownStrategyIsRejected() {
        assertThatThrownBy(() -> service.run(List.of("AAA"), "martingale", null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("strategy");
    }

    @Test
    void aggregateAveragesAcrossSymbols() {
        putBreakoutSeries("AAA");
        putBreakoutSeries("BBB");

        BacktestService.Report rep = service.run(List.of(), "buyhold", null, null);

        assertThat(rep.aggregate().symbolsTested()).isEqualTo(2);
        assertThat(rep.aggregate().winRatePct()).isEqualTo(100.0);
        assertThat(rep.results()).allSatisfy(r -> assertThat(r.buyHoldReturnPct()).isGreaterThan(0));
    }

    @Test
    void strategiesAreListed() {
        Map<String, String> strategies = service.strategies();
        assertThat(strategies).containsKeys("breakout", "buyhold");
    }

    @Test
    void regimeHistoryPicksUpBenchmarkBarsIngestedAfterAnEarlierRun() {
        List<PriceBar> first = flat(150); // < 201 bars: regime not computable yet
        store.insert("SPY", first, "test", "iex", Instant.EPOCH);
        store.insert("QQQ", first, "test", "iex", Instant.EPOCH);
        LocalDate early = first.get(first.size() - 1).date();
        assertThat(service.regimeHistory().at(early)).isEqualTo(MarketRegime.UNKNOWN);

        List<PriceBar> all = new ArrayList<>(first);
        for (int i = 0; i < 100; i++) {
            all.add(bar(all, 100, 100.5, 99.5, 100, 1_000_000));
        }
        List<PriceBar> added = all.subList(first.size(), all.size());
        store.insert("SPY", added, "test", "iex", Instant.EPOCH);
        store.insert("QQQ", added, "test", "iex", Instant.EPOCH);
        LocalDate later = all.get(all.size() - 1).date();

        assertThat(service.regimeHistory().at(later)).isNotEqualTo(MarketRegime.UNKNOWN);
    }
}
