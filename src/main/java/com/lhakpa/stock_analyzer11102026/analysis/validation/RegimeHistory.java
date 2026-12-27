package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer;
import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Point-in-time market regime per date, reconstructed from benchmark bar history and memoized —
 * the regime at date t uses only bars dated <= t (no look-ahead). Benchmarks need >=201 bars of
 * history before t for a computed regime; otherwise {@link MarketRegime#UNKNOWN}.
 */
public class RegimeHistory {

    private final List<PriceSeries> bench;
    private final MarketRegimeAnalyzer analyzer;
    private final Map<LocalDate, MarketRegime> cache = new ConcurrentHashMap<>(); // shared by concurrent backtests

    public RegimeHistory(Map<String, List<PriceBar>> benchBars, MarketRegimeAnalyzer analyzer) {
        this.analyzer = analyzer;
        this.bench = benchBars.entrySet().stream()
                .map(e -> new PriceSeries(e.getKey(), Timeframe.DAILY, e.getValue(),
                        new DataSourceInfo("stored", null, null, false, null)))
                .toList();
    }

    /** Regime as it would have been computed at the close of {@code date}. */
    public MarketRegime at(LocalDate date) {
        return cache.computeIfAbsent(date, d -> {
            List<PriceSeries> slices = bench.stream().map(s -> s.upTo(d)).toList();
            return analyzer.analyze(slices).regime();
        });
    }

    public int computedCount() { return cache.size(); }
}
