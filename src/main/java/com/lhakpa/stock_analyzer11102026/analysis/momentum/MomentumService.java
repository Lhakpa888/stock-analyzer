package com.lhakpa.stock_analyzer11102026.analysis.momentum;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Runs {@link MomentumBacktest} over stored adjusted bars: common stocks only (benchmark ETFs and anything the
 * symbol master lists as ETF or OTHER are left out; symbols the master does not know are kept). Read-only: it
 * never downloads prices and never places or suggests orders.
 */
public class MomentumService {

    private static final LocalDate FIRST = LocalDate.of(1900, 1, 1);
    private static final LocalDate LAST = LocalDate.of(9999, 1, 1);

    private final PriceBarStore store;
    private final JdbcTemplate jdbc;
    private final Set<String> benchmarks;
    private final String benchmark;
    private final int lookbackYears;

    public MomentumService(PriceBarStore store, JdbcTemplate jdbc, List<String> benchmarks, int lookbackYears) {
        this.store = store;
        this.jdbc = jdbc;
        this.benchmarks = new HashSet<>();
        benchmarks.forEach(b -> this.benchmarks.add(b.trim().toUpperCase(Locale.ROOT)));
        this.benchmark = benchmarks.isEmpty() ? "SPY" : benchmarks.get(0).trim().toUpperCase(Locale.ROOT);
        this.lookbackYears = lookbackYears;
    }

    /** How much stored history there is, and how many months that leaves to test. */
    public record History(LocalDate benchmarkFrom, LocalDate benchmarkTo, int benchmarkSessions, int stocks,
                          int stocksWithFullHistory, int testableMonths, int lookbackYearsSetting,
                          List<String> notes) { }

    public record Result(MomentumBacktest.Report report, History history) { }

    public Result backtest() {
        Map<String, List<PriceBar>> stocks = commonStocks();
        List<PriceBar> bench = store.load(benchmark, FIRST, LAST);
        return new Result(MomentumBacktest.run(stocks, bench, benchmark, MomentumBacktest.Rules.DEFAULT),
                history(stocks, bench));
    }

    /** The book version's test, with the stored history and how many book rebalances it leaves to test. */
    public record BookResult(MomentumBacktest.BookReport report, History history, int testableRebalances) { }

    public BookResult bookBacktest() {
        Map<String, List<PriceBar>> stocks = commonStocks();
        List<PriceBar> bench = store.load(benchmark, FIRST, LAST);
        List<LocalDate> cal = bench.stream().map(PriceBar::date).toList();
        int rebalances = Math.max(0, MomentumBacktest.bookRankDays(cal, MomentumBacktest.Rules.DEFAULT,
                MomentumBacktest.BookRules.DEFAULT).size() - 1);
        return new BookResult(MomentumBacktest.runBook(stocks, bench, benchmark, MomentumBacktest.Rules.DEFAULT,
                MomentumBacktest.BookRules.DEFAULT), history(stocks, bench), rebalances);
    }

    /** Today's book ranking, with each stock's beta, smoothness and the step that removed it. A list only. */
    public MomentumBacktest.BookRanking bookTop() {
        return MomentumBacktest.latestBook(commonStocks(), store.load(benchmark, FIRST, LAST),
                MomentumBacktest.Rules.DEFAULT, MomentumBacktest.BookRules.DEFAULT);
    }

    /** Today's ranking on the latest stored session. A list only: no orders are placed or suggested. */
    public MomentumBacktest.Ranking top() {
        return MomentumBacktest.latest(commonStocks(), store.load(benchmark, FIRST, LAST),
                MomentumBacktest.Rules.DEFAULT);
    }

    public History history() {
        Map<String, List<PriceBar>> stocks = commonStocks();
        return history(stocks, store.load(benchmark, FIRST, LAST));
    }

    History history(Map<String, List<PriceBar>> stocks, List<PriceBar> bench) {
        MomentumBacktest.Rules r = MomentumBacktest.Rules.DEFAULT;
        LocalDate from = bench.isEmpty() ? null : bench.get(0).date();
        LocalDate to = bench.isEmpty() ? null : bench.get(bench.size() - 1).date();
        long full = stocks.values().stream().filter(b -> !b.isEmpty() && from != null
                && !b.get(0).date().isAfter(from.plusDays(7))).count();
        List<LocalDate> cal = bench.stream().map(PriceBar::date).toList();
        int testable = (int) Math.max(0,
                MomentumBacktest.rankDays(cal).stream().filter(i -> i >= r.lookbackSessions()).count() - 1);
        List<String> notes = List.of(
                "The first " + r.lookbackSessions() + " sessions are used up by the ranking, so " + testable
                        + " months can be tested.",
                "Downloads keep " + lookbackYears + " years for new symbols (INGESTION_LOOKBACK_YEARS). Raising it "
                        + "does not refill symbols already stored: later runs only add newer bars, and a symbol is "
                        + "reloaded with the longer history only when its adjusted prices change, such as after a split.",
                "How far back Alpaca's daily bars go depends on the account's data plan; check it before a large "
                        + "download.");
        return new History(from, to, bench.size(), stocks.size(), (int) full, testable, lookbackYears, notes);
    }

    private Map<String, List<PriceBar>> commonStocks() {
        Set<String> notStock = new HashSet<>(jdbc.queryForList(
                "SELECT symbol FROM symbol_master WHERE asset_type <> 'STOCK'", String.class));
        Map<String, List<PriceBar>> out = new LinkedHashMap<>();
        store.loadAll(FIRST, LAST).forEach((s, bars) -> {
            if (!benchmarks.contains(s) && !notStock.contains(s)) {
                out.put(s, bars);
            }
        });
        return out;
    }
}
