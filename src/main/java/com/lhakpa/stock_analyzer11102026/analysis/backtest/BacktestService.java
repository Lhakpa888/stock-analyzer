package com.lhakpa.stock_analyzer11102026.analysis.backtest;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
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

    private final PriceBarStore store;
    private final Set<String> excluded;
    private final BacktestEngine engine = new BacktestEngine();
    private final Map<String, BacktestStrategy> strategies;

    public BacktestService(PriceBarStore store, List<String> excludedSymbols, ScoringProperties props) {
        this.store = store;
        this.excluded = excludedSymbols.stream().map(s -> s.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toSet());
        this.strategies = Map.of(
                "breakout", new BreakoutStrategy(props),
                "buyhold", new BuyHoldStrategy());
    }

    public Map<String, String> strategies() {
        Map<String, String> out = new LinkedHashMap<>();
        strategies.forEach((k, v) -> out.put(k, v.getClass().getSimpleName()));
        return out;
    }

    public Report run(List<String> requested, String strategyName, LocalDate from, LocalDate to) {
        BacktestStrategy strategy = strategies.get(strategyName == null ? "" : strategyName.toLowerCase(Locale.ROOT));
        if (strategy == null) {
            throw new IllegalArgumentException(
                    "Unknown strategy '" + strategyName + "'; available: " + String.join(", ", strategies.keySet()));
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
            results.add(engine.run(sym, bars, strategy));
        }
        return new Report(strategy.name(), start, end, results, skipped, aggregate(results), List.of(
                "Signals on close, fills at next open; intra-bar stops fill at stop or open on gaps",
                "All-in sizing, no commissions/dividends/slippage; benchmark ETFs excluded",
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
