package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.validation.RegimeHistory;
import com.lhakpa.stock_analyzer11102026.analysis.validation.StatMethods;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Runs {@link BacktestEngine} over stored daily bars. Default universe = every stored symbol except benchmark ETFs.
 * Equal-weight aggregate across symbols; per-symbol results stay explainable.
 */
public class BacktestService {

    /** Default transaction cost: 5 bps per side (10 bps round trip) applied by the engine. */
    public static final double DEFAULT_COST_BPS = 5.0;
    /** Walk-forward evaluation windows per run: back-to-back spans of equal calendar length. */
    public static final int WALK_FORWARD_WINDOWS = 4;
    /** Cluster-bootstrap resamples for the out-of-sample confidence range. */
    private static final int BOOTSTRAP_REPS = 2000;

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

    /** Warm-up bars of the named strategy (1 when unknown). */
    public int warmupBars(String strategyName) {
        BacktestStrategy s = strategy(strategyName == null ? "" : strategyName.toLowerCase(Locale.ROOT), null);
        return s == null ? 1 : s.warmupBars();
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
     *                See {@link #split} for purging and the walk-forward windows.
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
                    null, null, new Split(oosFrom, null, null, 0, null, null, null, List.of(),
                    "No stored price history"), List.of("No stored price history; run price ingestion first"));
        }
        LocalDate end = to != null ? to : store.latestTradeDate().orElse(LocalDate.now());
        LocalDate start = from != null ? from : end.minusYears(3);

        List<BacktestResult> results = new ArrayList<>();
        List<SkippedSymbol> skipped = new ArrayList<>();
        Map<String, List<PriceBar>> loaded = new LinkedHashMap<>();
        for (String sym : symbols) {
            List<PriceBar> bars = withWarmup(store.load(sym,
                    start.minusDays(2L * strategy.warmupBars() + 10), end), start, strategy.warmupBars());
            loaded.put(sym, bars);
            if (bars.size() <= strategy.warmupBars()) {
                skipped.add(new SkippedSymbol(sym, bars.size() + " bars < warmup " + strategy.warmupBars()));
                continue;
            }
            results.add(engine.run(sym, bars, strategy, costBps, slippageBps, sizing, riskPct));
        }
        Split split = split(results, strategy.warmupBars(), oosFrom, sizing == BacktestEngine.Sizing.ALL_IN,
                r -> loaded.get(r.symbol()));
        return new Report(strategy.name(), start, end, results, skipped, aggregate(results),
                split.inSample(), split.outOfSample(), split, List.of(
                "Signals on close, fills at next open; intra-bar stops fill at stop or open on gaps",
                sizing + " sizing; " + costBps + "bps/side cost + " + slippageBps
                        + "bps/side slippage modeled; no dividends; benchmark ETFs excluded",
                oosFrom == null ? "Single-segment run (no IS/OOS split requested)"
                        : "IS/OOS split at " + oosFrom + " partitions trade stats only — continuous history;"
                        + " in-sample trades still open at the cutoff are purged",
                "Walk-forward windows evaluate fixed rules across time; no parameters are fitted on any window",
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

    /**
     * Out-of-sample rollup of finished per-symbol results, loading each symbol's bars from the store.
     * @param cutoff trades entered on/after it are out-of-sample; null = no IS/OOS rows (windows only)
     * @param allIn  strategy return per segment is reported only for ALL_IN sizing, where compounding
     *               the segment's trade returns equals the equity path
     */
    public Split split(List<BacktestResult> results, String strategyName, LocalDate cutoff, boolean allIn) {
        return split(results, warmupBars(strategyName), cutoff, allIn,
                r -> r.from() == null || r.asOf() == null ? List.of() : store.load(r.symbol(), r.from(), r.asOf()));
    }

    /**
     * <ul>
     *   <li>In-sample = entered and exited before the cutoff. Trades entered before it but exiting on/after
     *       it are purged — their outcome is measured on held-out prices (same rule as {@code DevOosSplit}).</li>
     *   <li>Each segment and window carries the equal-weight buy-hold return over the same dates, chained
     *       close-to-close from the first evaluated bar (the engine's buy-hold base).</li>
     *   <li>Windows cut the evaluated span into {@value #WALK_FORWARD_WINDOWS} back-to-back equal calendar
     *       spans; trades belong to the window of their entry date.</li>
     *   <li>The out-of-sample average trade return gets a symbol-clustered bootstrap 95% range and a
     *       {@link StatMethods#classify} label against a 0% (cash) baseline.</li>
     * </ul>
     */
    private static Split split(List<BacktestResult> results, int warmupBars, LocalDate cutoff, boolean allIn,
                               Function<BacktestResult, List<PriceBar>> barsOf) {
        Map<String, List<PriceBar>> evalBars = new LinkedHashMap<>();
        for (BacktestResult r : results) {
            List<PriceBar> bars = barsOf.apply(r);
            if (bars == null) {
                continue;
            }
            int w = Math.min(Math.max(warmupBars, 1), Math.max(bars.size() - 1, 1)); // the engine's warm-up rule
            if (bars.size() > w) {
                evalBars.put(r.symbol(), bars.subList(w, bars.size()));
            }
        }
        Aggregate inSample = null, outOfSample = null;
        int purged = 0;
        Double ciLo = null, ciHi = null;
        String evidence = null;
        if (cutoff != null) {
            inSample = rollup(results, evalBars, null, cutoff, allIn,
                    t -> t.entryDate().isBefore(cutoff) && t.exitDate().isBefore(cutoff));
            outOfSample = rollup(results, evalBars, cutoff, null, allIn, t -> !t.entryDate().isBefore(cutoff));
            purged = (int) results.stream().flatMap(r -> r.trades().stream())
                    .filter(t -> t.entryDate().isBefore(cutoff) && !t.exitDate().isBefore(cutoff)).count();
            List<Double> values = new ArrayList<>();
            List<String> clusters = new ArrayList<>();
            for (BacktestResult r : results) {
                for (BacktestResult.Trade t : r.trades()) {
                    if (!t.entryDate().isBefore(cutoff)) {
                        values.add(t.returnPct());
                        clusters.add(r.symbol());
                    }
                }
            }
            double[] ci = StatMethods.clusterBootstrapCi95(values, clusters, BOOTSTRAP_REPS);
            ciLo = Double.isNaN(ci[0]) ? null : r2(ci[0]);
            ciHi = Double.isNaN(ci[1]) ? null : r2(ci[1]);
            evidence = StatMethods.classify(values.size(), outOfSample.avgReturnPct(), ciLo, ciHi, null).name();
        }
        List<Window> windows = windows(results, evalBars, allIn);
        return new Split(cutoff, inSample, outOfSample, purged, ciLo, ciHi, evidence, windows,
                windowSummary(windows));
    }

    private static List<Window> windows(List<BacktestResult> results, Map<String, List<PriceBar>> evalBars,
                                        boolean allIn) {
        LocalDate first = evalBars.values().stream().map(b -> b.get(0).date())
                .min(LocalDate::compareTo).orElse(null);
        LocalDate last = evalBars.values().stream().map(b -> b.get(b.size() - 1).date())
                .max(LocalDate::compareTo).orElse(null);
        if (first == null || last.toEpochDay() - first.toEpochDay() + 1 < WALK_FORWARD_WINDOWS) {
            return List.of();
        }
        long span = last.toEpochDay() - first.toEpochDay() + 1;
        List<Window> out = new ArrayList<>();
        for (int i = 0; i < WALK_FORWARD_WINDOWS; i++) {
            LocalDate a = first.plusDays(span * i / WALK_FORWARD_WINDOWS);
            LocalDate b = first.plusDays(span * (i + 1) / WALK_FORWARD_WINDOWS); // exclusive
            out.add(new Window(a, b.minusDays(1), rollup(results, evalBars, a, b, allIn,
                    t -> !t.entryDate().isBefore(a) && t.entryDate().isBefore(b))));
        }
        return out;
    }

    private static String windowSummary(List<Window> windows) {
        if (windows.isEmpty()) {
            return "Too little history for walk-forward windows";
        }
        List<Aggregate> traded = windows.stream().map(Window::stats).filter(a -> a.totalTrades() > 0).toList();
        long positive = traded.stream().filter(a -> a.avgReturnPct() != null && a.avgReturnPct() > 0).count();
        String out = "Average trade return positive in " + positive + " of " + windows.size() + " windows";
        if (traded.size() < windows.size()) {
            out += " (" + (windows.size() - traded.size()) + " with no trades)";
        }
        List<Aggregate> compared = windows.stream().map(Window::stats)
                .filter(a -> a.equalWeightReturnPct() != null && a.avgBuyHoldReturnPct() != null).toList();
        if (!compared.isEmpty()) {
            long beat = compared.stream().filter(a -> a.equalWeightReturnPct() > a.avgBuyHoldReturnPct()).count();
            out += "; strategy beat buy-hold in " + beat + " of " + compared.size();
        }
        return out;
    }

    /**
     * Stats for trades kept by {@code keep} plus, over the dates [from, to) ({@code null} = open end),
     * equal-weight buy-hold and (all-in only) compounded strategy return across symbols evaluated then.
     */
    private static Aggregate rollup(List<BacktestResult> rs, Map<String, List<PriceBar>> evalBars,
                                    LocalDate from, LocalDate to, boolean allIn,
                                    Predicate<BacktestResult.Trade> keep) {
        Aggregate trades = segment(rs, keep);
        List<Double> buyHold = new ArrayList<>();
        List<Double> strat = new ArrayList<>();
        for (BacktestResult r : rs) {
            List<PriceBar> bars = evalBars.get(r.symbol());
            Double bh = bars == null ? null : buyHold(bars, from, to);
            if (bh == null) {
                continue; // not evaluated during these dates
            }
            buyHold.add(bh);
            double growth = 1;
            for (BacktestResult.Trade t : r.trades()) {
                if (keep.test(t)) {
                    growth *= 1 + t.returnPct() / 100;
                }
            }
            strat.add((growth - 1) * 100);
        }
        return new Aggregate(buyHold.size(), trades.totalTrades(), trades.winRatePct(), trades.avgReturnPct(),
                trades.avgR(),
                allIn && !strat.isEmpty() ? r2(strat.stream().mapToDouble(Double::doubleValue).average().orElse(0))
                        : null,
                buyHold.isEmpty() ? null : r2(buyHold.stream().mapToDouble(Double::doubleValue).average().orElse(0)),
                trades.profitFactor());
    }

    /** Close-to-close return over [from, to), based on the last close before {@code from}; null if no bars. */
    private static Double buyHold(List<PriceBar> bars, LocalDate from, LocalDate to) {
        Double base = null, end = null;
        for (PriceBar b : bars) {
            boolean before = from != null && b.date().isBefore(from);
            boolean inside = !before && (to == null || b.date().isBefore(to));
            if (before) {
                base = b.close();
            } else if (inside) {
                if (base == null) {
                    base = b.close(); // window opens at the first evaluated bar
                }
                end = b.close();
            }
        }
        return base == null || end == null || base <= 0 ? null : (end / base - 1) * 100;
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
                         Aggregate inSample, Aggregate outOfSample, Split split, List<String> notes) {
    }

    /**
     * Out-of-sample view of a run. {@code inSample}/{@code outOfSample}, the purge count and the
     * confidence range are null/0 without a cutoff; windows are always attempted.
     */
    public record Split(LocalDate cutoff, Aggregate inSample, Aggregate outOfSample, int purgedTrades,
                        Double oosCi95LoPct, Double oosCi95HiPct, String oosEvidence,
                        List<Window> windows, String windowSummary) {
    }

    /** One walk-forward evaluation window, both dates inclusive. */
    public record Window(LocalDate from, LocalDate to, Aggregate stats) {
    }

    public record SkippedSymbol(String symbol, String reason) {
    }

    public record Aggregate(int symbolsTested, int totalTrades, Double winRatePct, Double avgReturnPct,
                            Double avgR, Double equalWeightReturnPct, Double avgBuyHoldReturnPct,
                            Double profitFactor) {
    }
}
