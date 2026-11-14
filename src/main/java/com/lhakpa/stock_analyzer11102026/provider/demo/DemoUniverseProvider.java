package com.lhakpa.stock_analyzer11102026.provider.demo;

import com.lhakpa.stock_analyzer11102026.provider.UniverseProvider;

import java.util.List;

/** Demo universe: the synthetic equity profiles (benchmarks excluded — they are not scan candidates). */
public class DemoUniverseProvider implements UniverseProvider {

    private static final List<String> BENCHMARKS = List.of("SPY", "QQQ");

    @Override
    public List<String> tickers() {
        return DemoProfiles.PRICES.keySet().stream().filter(t -> !BENCHMARKS.contains(t)).sorted().toList();
    }

    @Override
    public String name() {
        return "Demo (synthetic)";
    }
}
