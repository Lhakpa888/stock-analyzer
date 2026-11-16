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

    private RegimeHistory regimeHistory() {
        Map<String, List<PriceBar>> bench = new LinkedHashMap<>();
        for (String b : excluded) {
            bench.put(b, store.load(b, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1)));
        }
        return new RegimeHistory(bench, regimeAnalyzer);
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
                    new Aggregate(0, 0, null, null, null, null, null),
                    List.of("No stored price history; run price ingestion first"));
        }
        LocalDate end = to != null ? to : store.latestTradeDate().orElse(LocalDate.now());
        LocalDate start = from != null ? from : end.minusYears(3);

        List<BacktestResult> results = new ArrayList<>();
        List<SkippedSymbol> skipped = new ArrayList<>();
        for (String sym : symbols) {
            List<PriceBar> bars = store.load(sym, start, end);
            if (bars.size() <= strategy.warmupBars()) {
                skipped.add(new SkippedSymbol(sym, bars.size() + " bars < warmup " + strategy.warmupBars()));
                continue;
            }
            results.add(engine.run(sym, bars, strategy, DEFAULT_COST_BPS));
        }
        return new Report(strategy.name(), start, end, results, skipped, aggregate(results), List.of(
                "Signals on close, fills at next open; intra-bar stops fill at stop or open on gaps",
                "All-in sizing; " + DEFAULT_COST_BPS + "bps/side cost modeled; no dividends; benchmark ETFs excluded",
                "Historical simulation only — not a prediction of future performance"));
    }

    private static Aggregate aggregate(List<BacktestResult> rs) {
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
        return new Aggregate(n, trades,
                trades == 0 ? null : r2(wins * 100.0 / trades),
                Double.isNaN(avgRet) ? null : r2(avgRet), Double.isNaN(avgR) ? null : r2(avgR),
                Double.isNaN(eq) ? null : r2(eq), Double.isNaN(bh) ? null : r2(bh));
    }

    private static double r2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    public record Report(String strategy, LocalDate from, LocalDate to, List<BacktestResult> results,
                         List<SkippedSymbol> skipped, Aggregate aggregate, List<String> notes) {
    }

    public record SkippedSymbol(String symbol, String reason) {
    }

    public record Aggregate(int symbolsTested, int totalTrades, Double winRatePct, Double avgReturnPct,
                            Double avgR, Double equalWeightReturnPct, Double avgBuyHoldReturnPct) {
    }
}
