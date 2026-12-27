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

    // ── out-of-sample split + walk-forward windows ───────────────────────────

    /** {@code n} weekday bars closing at 100, 101, 102, … so buy-hold over any span is known. */
    private List<PriceBar> rising(String symbol, int n) {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2024, 1, 1);
        for (int i = 0; i < n; i++) {
            double c = 100 + i;
            bars.add(new PriceBar(d, c, c + 0.5, c - 0.5, c, 1_000_000));
            d = d.getDayOfWeek() == java.time.DayOfWeek.FRIDAY ? d.plusDays(3) : d.plusDays(1);
        }
        store.insert(symbol, bars, "test", "iex", Instant.EPOCH);
        return bars;
    }

    private static BacktestResult.Trade trade(LocalDate in, LocalDate out, double retPct) {
        return new BacktestResult.Trade(in, 100, out, 100 * (1 + retPct / 100), 95, retPct, retPct / 5,
                (int) (out.toEpochDay() - in.toEpochDay()), "SIGNAL_EXIT", "test");
    }

    private static BacktestResult result(String symbol, List<PriceBar> bars, List<BacktestResult.Trade> trades) {
        return new BacktestResult(symbol, "buyhold", bars.get(0).date(), bars.get(bars.size() - 1).date(),
                bars.size(), trades, null, null, null, null, null, null, null, null, null, null, null,
                0, 0, "ALL_IN", List.of());
    }

    @Test
    void tradesThatCrossTheCutoffArePurgedFromInSample() {
        List<PriceBar> b = rising("AAA", 300);
        LocalDate cutoff = b.get(150).date();
        var r = result("AAA", b, List.of(
                trade(b.get(10).date(), b.get(20).date(), 5),     // in-sample
                trade(b.get(140).date(), b.get(160).date(), 7),   // straddles → purged
                trade(b.get(200).date(), b.get(210).date(), -3))); // out-of-sample

        BacktestService.Split s = service.split(List.of(r), "buyhold", cutoff, true);

        assertThat(s.purgedTrades()).isEqualTo(1);
        assertThat(s.inSample().totalTrades()).isEqualTo(1);
        assertThat(s.inSample().avgReturnPct()).isEqualTo(5.0);
        assertThat(s.outOfSample().totalTrades()).isEqualTo(1);
        assertThat(s.outOfSample().avgReturnPct()).isEqualTo(-3.0);
    }

    @Test
    void segmentsCarryBuyHoldOverTheSameDates() {
        List<PriceBar> b = rising("AAA", 300); // buyhold warm-up is 1 bar → evaluation starts at bar 1
        LocalDate cutoff = b.get(150).date();
        var r = result("AAA", b, List.of(trade(b.get(10).date(), b.get(20).date(), 5),
                trade(b.get(30).date(), b.get(40).date(), 10)));

        BacktestService.Split s = service.split(List.of(r), "buyhold", cutoff, true);

        // in-sample: close of bar 1 (101) → last close before the cutoff (bar 149 = 249)
        assertThat(s.inSample().avgBuyHoldReturnPct()).isEqualTo(Math.round((249.0 / 101 - 1) * 10000) / 100.0);
        // out-of-sample chains on: 249 → last close (bar 299 = 399)
        assertThat(s.outOfSample().avgBuyHoldReturnPct()).isEqualTo(Math.round((399.0 / 249 - 1) * 10000) / 100.0);
        // all-in sizing: strategy return compounds the segment's trades (1.05 × 1.10)
        assertThat(s.inSample().equalWeightReturnPct()).isEqualTo(15.5);
        assertThat(s.outOfSample().equalWeightReturnPct()).isEqualTo(0.0);
    }

    @Test
    void strategySegmentReturnIsLeftOutForRiskBasedSizing() {
        List<PriceBar> b = rising("AAA", 300);
        var r = result("AAA", b, List.of(trade(b.get(10).date(), b.get(20).date(), 5)));

        BacktestService.Split s = service.split(List.of(r), "buyhold", b.get(150).date(), false);

        assertThat(s.inSample().equalWeightReturnPct()).isNull();
        assertThat(s.inSample().avgBuyHoldReturnPct()).isNotNull();
    }

    @Test
    void walkForwardWindowsAreBackToBackAndHoldEveryTradeOnce() {
        List<PriceBar> b = rising("AAA", 300);
        var r = result("AAA", b, List.of(
                trade(b.get(10).date(), b.get(20).date(), 5),
                trade(b.get(140).date(), b.get(160).date(), 7),
                trade(b.get(200).date(), b.get(210).date(), -3),
                trade(b.get(290).date(), b.get(299).date(), 2)));

        BacktestService.Split s = service.split(List.of(r), "buyhold", null, true);

        assertThat(s.windows()).hasSize(BacktestService.WALK_FORWARD_WINDOWS);
        assertThat(s.windows().get(0).from()).isEqualTo(b.get(1).date());
        assertThat(s.windows().get(s.windows().size() - 1).to()).isEqualTo(b.get(299).date());
        for (int i = 1; i < s.windows().size(); i++) {
            assertThat(s.windows().get(i).from()).isEqualTo(s.windows().get(i - 1).to().plusDays(1));
        }
        assertThat(s.windows().stream().mapToInt(w -> w.stats().totalTrades()).sum()).isEqualTo(4);
        assertThat(s.windowSummary()).contains("of 4 windows");
        // no cutoff requested → no in/out-of-sample rows
        assertThat(s.inSample()).isNull();
        assertThat(s.outOfSample()).isNull();
    }

    @Test
    void outOfSampleBelowThirtyTradesIsLabelledTooFew() {
        List<PriceBar> b = rising("AAA", 300);
        var r = result("AAA", b, List.of(trade(b.get(200).date(), b.get(210).date(), 4)));

        BacktestService.Split s = service.split(List.of(r), "buyhold", b.get(150).date(), true);

        assertThat(s.oosEvidence()).isEqualTo("INSUFFICIENT_SAMPLE");
    }

    @Test
    void outOfSampleConfidenceRangeUsesSymbolClusters() {
        List<BacktestResult> rs = new ArrayList<>();
        for (String sym : List.of("AAA", "BBB")) {
            List<PriceBar> b = rising(sym, 300);
            List<BacktestResult.Trade> ts = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                ts.add(trade(b.get(160 + i * 6).date(), b.get(163 + i * 6).date(), sym.equals("AAA") ? 2 : 4));
            }
            rs.add(result(sym, b, ts));
        }

        BacktestService.Split s = service.split(rs, "buyhold", rs.get(0).trades().get(0).entryDate(), true);

        assertThat(s.outOfSample().totalTrades()).isEqualTo(40);
        assertThat(s.oosCi95LoPct()).isGreaterThanOrEqualTo(2.0);
        assertThat(s.oosCi95HiPct()).isLessThanOrEqualTo(4.0);
        assertThat(s.oosEvidence()).isEqualTo("PROMISING_OUT_OF_SAMPLE");
    }

    @Test
    void runReportsTheSplitWhenAHoldOutDateIsGiven() {
        List<PriceBar> b = rising("AAA", 300);

        BacktestService.Report rep = service.run(List.of("AAA"), "buyhold", null, null,
                BacktestService.DEFAULT_COST_BPS, 0, BacktestEngine.Sizing.ALL_IN, 0, b.get(150).date());

        assertThat(rep.split().cutoff()).isEqualTo(b.get(150).date());
        assertThat(rep.inSample()).isEqualTo(rep.split().inSample());
        assertThat(rep.outOfSample().avgBuyHoldReturnPct()).isNotNull();
        assertThat(rep.split().windows()).isNotEmpty();
    }
}
