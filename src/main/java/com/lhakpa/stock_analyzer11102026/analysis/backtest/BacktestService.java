package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.validation.RegimeHistory;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Runs {@link BacktestEngine} over stored daily bars. Default universe = every stored symbol except benchmark ETFs.
 * Equal-weight aggregate across symbols; per-symbol results stay explainable.
 */
public class BacktestService {

    /** Default transaction cost: 5 bps per side (10 bps round trip) applied by the engine. */
    public static final double DEFAULT_COST_BPS = 5.0;

    private final PriceBarStore store;
    private final Set<String> excluded;
    private final BacktestEngine engine = new BacktestEngine();
    private final Map<String, BacktestStrategy> strategies;
    private final MarketRegimeAnalyzer regimeAnalyzer;
    private final ScoringProperties props;
    /** Benchmark bars and the regime history built from them; rebuilt when the stored bars change. */
    private record CachedRegimes(Map<String, List<PriceBar>> bench, RegimeHistory history) { }

    private volatile CachedRegimes cachedRegimes;

    public BacktestService(PriceBarStore store, List<String> excludedSymbols, ScoringProperties props) {
        this(store, excludedSymbols, props, new MarketRegimeAnalyzer(props));
    }

    public BacktestService(PriceBarStore store, List<String> excludedSymbols, ScoringProperties props,
                           MarketRegimeAnalyzer regimeAnalyzer) {
        this.store = store;
        this.excluded = excludedSymbols.stream().map(s -> s.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toSet());
        this.props = props;
        this.regimeAnalyzer = regimeAnalyzer;
        this.strategies = Map.of(
                "breakout", new BreakoutStrategy(props),
                "buyhold", new BuyHoldStrategy());
    }

    /** Strategies requiring point-in-time regime history are instantiated per run. */
    private BacktestStrategy strategy(String name, RegimeHistory regimes) {
        return switch (name) {
            case "momentum_breakout" -> new MomentumBreakoutStrategy(regimes);
            case "pullback_entry" -> new PullbackEntryStrategy(regimes);
            default -> strategies.get(name);
        };
    }

    RegimeHistory regimeHistory() {
        Map<String, List<PriceBar>> bench = new LinkedHashMap<>();
        for (String b : excluded) {
            bench.put(b, store.load(b, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1)));
        }
        CachedRegimes cached = cachedRegimes;
        if (cached != null && cached.bench().equals(bench)) {
            return cached.history(); // same benchmark bars → reuse the memoized regimes
        }
        RegimeHistory history = new RegimeHistory(bench, regimeAnalyzer);
        cachedRegimes = new CachedRegimes(bench, history);
        return history;
    }

    public Map<String, String> strategies() {
        Map<String, String> out = new LinkedHashMap<>();
        strategies.forEach((k, v) -> out.put(k, v.getClass().getSimpleName()));
        out.put("momentum_breakout", MomentumBreakoutStrategy.class.getSimpleName());
        out.put("pullback_entry", PullbackEntryStrategy.class.getSimpleName());
        return out;
    }

    private List<String> strategyNames() {
        return new ArrayList<>(strategies().keySet());
    }

    public Report run(List<String> requested, String strategyName, LocalDate from, LocalDate to) {
        return run(requested, strategyName, from, to, DEFAULT_COST_BPS, 0,
                BacktestEngine.Sizing.ALL_IN, 0, null);
    }

    /**
     * Full-parameter run.
     * @param oosFrom trades entered on/after this date form the out-of-sample segment;
     *                null = single-segment run. Segments share the continuous bar history —
     *                the split only partitions trade statistics, never feeds future data.
     */
    public Report run(List<String> requested, String strategyName, LocalDate from, LocalDate to,
                      double costBps, double slippageBps, BacktestEngine.Sizing sizing,
                      double riskPct, LocalDate oosFrom) {
        String key = strategyName == null ? "" : strategyName.toLowerCase(Locale.ROOT);
        RegimeHistory regimes = regimeHistory();
        BacktestStrategy strategy = strategy(key, regimes);
        if (strategy == null) {
            throw new IllegalArgumentException(
                    "Unknown strategy '" + strategyName + "'; available: " + String.join(", ", strategyNames()));
        }
        List<String> symbols = requested == null || requested.isEmpty()
                ? store.symbols().stream().filter(s -> !excluded.contains(s)).toList()
                : requested.stream().map(s -> s.trim().toUpperCase(Locale.ROOT)).filter(s -> !s.isEmpty()).toList();
        if (symbols.isEmpty()) {
            return new Report(strategy.name(), from, to, List.of(), List.of(),
                    new Aggregate(0, 0, null, null, null, null, null, null),
                    null, null, List.of("No stored price history; run price ingestion first"));
        }
        LocalDate end = to != null ? to : store.latestTradeDate().orElse(LocalDate.now());
        LocalDate start = from != null ? from : end.minusYears(3);

        List<BacktestResult> results = new ArrayList<>();
        List<SkippedSymbol> skipped = new ArrayList<>();
        for (String sym : symbols) {
            List<PriceBar> bars = withWarmup(store.load(sym,
                    start.minusDays(2L * strategy.warmupBars() + 10), end), start, strategy.warmupBars());
            if (bars.size() <= strategy.warmupBars()) {
                skipped.add(new SkippedSymbol(sym, bars.size() + " bars < warmup " + strategy.warmupBars()));
                continue;
            }
            results.add(engine.run(sym, bars, strategy, costBps, slippageBps, sizing, riskPct));
        }
        Aggregate inSample = null, outOfSample = null;
        if (oosFrom != null) {
            inSample = segment(results, t -> t.entryDate().isBefore(oosFrom));
            outOfSample = segment(results, t -> !t.entryDate().isBefore(oosFrom));
        }
        return new Report(strategy.name(), start, end, results, skipped, aggregate(results),
                inSample, outOfSample, List.of(
                "Signals on close, fills at next open; intra-bar stops fill at stop or open on gaps",
                sizing + " sizing; " + costBps + "bps/side cost + " + slippageBps
                        + "bps/side slippage modeled; no dividends; benchmark ETFs excluded",
                oosFrom == null ? "Single-segment run (no IS/OOS split requested)"
                        : "IS/OOS split at " + oosFrom + " partitions trade stats only — continuous history",
                "Per-symbol independent runs; no portfolio-level capital constraints",
                "Historical simulation only — not a prediction of future performance"));
    }

    /**
     * Keeps up to {@code warmup} bars before {@code start} plus everything from {@code start} on, so the strategy
     * warms up on earlier history and evaluation begins at the requested start (later only if history is short).
     */
    static List<PriceBar> withWarmup(List<PriceBar> bars, LocalDate start, int warmup) {
        int first = 0;
        while (first < bars.size() && bars.get(first).date().isBefore(start)) {
            first++;
        }
        return bars.subList(Math.max(0, first - warmup), bars.size());
    }

    /** Trade-level stats restricted to a date segment (in/out-of-sample split). */
    public static Aggregate segment(List<BacktestResult> rs,
                                     java.util.function.Predicate<BacktestResult.Trade> keep) {
        List<BacktestResult.Trade> ts = rs.stream().flatMap(r -> r.trades().stream())
                .filter(keep).toList();
        int n = ts.size();
        long wins = ts.stream().filter(t -> t.returnPct() > 0).count();
        double avg = n == 0 ? Double.NaN : ts.stream().mapToDouble(BacktestResult.Trade::returnPct).average().orElse(0);
        double avgR = n == 0 ? Double.NaN : ts.stream().mapToDouble(BacktestResult.Trade::rMultiple).average().orElse(0);
        double gw = ts.stream().mapToDouble(BacktestResult.Trade::returnPct).filter(v -> v > 0).sum();
        double gl = -ts.stream().mapToDouble(BacktestResult.Trade::returnPct).filter(v -> v < 0).sum();
        return new Aggregate(rs.size(), n,
                n == 0 ? null : r2(wins * 100.0 / n),
                Double.isNaN(avg) ? null : r2(avg),
                Double.isNaN(avgR) ? null : r2(avgR),
                null, null, gl <= 0 ? null : r2(gw / gl));
    }

    public static Aggregate aggregate(List<BacktestResult> rs) {
        int n = rs.size();
        int trades = rs.stream().mapToInt(r -> r.trades().size()).sum();
        double avgRet = rs.stream().filter(r -> r.avgReturnPct() != null)
                .mapToDouble(BacktestResult::avgReturnPct).average().orElse(Double.NaN);
        double avgR = rs.stream().filter(r -> r.avgR() != null)
                .mapToDouble(BacktestResult::avgR).average().orElse(Double.NaN);
        double eq = rs.stream().filter(r -> r.totalReturnPct() != null)
                .mapToDouble(BacktestResult::totalReturnPct).average().orElse(Double.NaN);
        double bh = rs.stream().filter(r -> r.buyHoldReturnPct() != null)
                .mapToDouble(BacktestResult::buyHoldReturnPct).average().orElse(Double.NaN);
        long wins = rs.stream().flatMap(r -> r.trades().stream()).filter(t -> t.returnPct() > 0).count();
        double gw = rs.stream().flatMap(r -> r.trades().stream())
                .mapToDouble(BacktestResult.Trade::returnPct).filter(v -> v > 0).sum();
        double gl = -rs.stream().flatMap(r -> r.trades().stream())
                .mapToDouble(BacktestResult.Trade::returnPct).filter(v -> v < 0).sum();
        return new Aggregate(n, trades,
                trades == 0 ? null : r2(wins * 100.0 / trades),
                Double.isNaN(avgRet) ? null : r2(avgRet), Double.isNaN(avgR) ? null : r2(avgR),
                Double.isNaN(eq) ? null : r2(eq), Double.isNaN(bh) ? null : r2(bh),
                gl <= 0 ? null : r2(gw / gl));
    }

    private static double r2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    public record Report(String strategy, LocalDate from, LocalDate to, List<BacktestResult> results,
                         List<SkippedSymbol> skipped, Aggregate aggregate,
                         Aggregate inSample, Aggregate outOfSample, List<String> notes) {
    }

    public record SkippedSymbol(String symbol, String reason) {
    }

    public record Aggregate(int symbolsTested, int totalTrades, Double winRatePct, Double avgReturnPct,
                            Double avgR, Double equalWeightReturnPct, Double avgBuyHoldReturnPct,
                            Double profitFactor) {
    }
}
