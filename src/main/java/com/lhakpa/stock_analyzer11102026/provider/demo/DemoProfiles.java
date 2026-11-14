package com.lhakpa.stock_analyzer11102026.provider.demo;

import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary.Change;

import java.util.List;
import java.util.Map;

/**
 * Parameters for SYNTHETIC demo data. Ticker symbols are borrowed only so the UI can be exercised offline;
 * generated prices, fundamentals and holdings do not describe the real companies.
 */
final class DemoProfiles {

    static final String SOURCE = "DEMO synthetic fixture data — not real market data";

    record Price(long seed, double dailyDriftPct, double dailyVolPct, double lastPrice, long baseVolume) {
    }

    record Fundamentals(String name, double annualEps, double annualEpsGrowth, double recentAcceleration,
                        double annualRevenue, double revenueGrowth, double shares, double equity) {
    }

    record Holdings(List<Change> changes, double weightPct) {
    }

    static final Map<String, Price> PRICES = Map.of(
            "AAPL", new Price(11, 0.09, 1.4, 45, 6_000_000),
            "MSFT", new Price(12, 0.07, 1.2, 48, 4_000_000),
            "GOOG", new Price(13, 0.06, 1.6, 35, 5_000_000),
            "NVDA", new Price(14, 0.14, 2.6, 28, 12_000_000),
            "INTC", new Price(15, -0.04, 2.0, 22, 9_000_000),
            "AMD", new Price(159, 0.12, 1.6, 38, 3_000_000),
            "SPY", new Price(1, 0.045, 0.9, 500, 70_000_000),
            "QQQ", new Price(2, 0.055, 1.2, 430, 45_000_000));

    static final Map<String, Fundamentals> FUNDAMENTALS = Map.of(
            "AAPL", new Fundamentals("Demo Apple-like Co (synthetic)", 2.0, 0.28, 0.15, 40e9, 0.22, 1.0e9, 9e9),
            "MSFT", new Fundamentals("Demo Microsoft-like Co (synthetic)", 2.4, 0.18, 0.0, 30e9, 0.15, 0.8e9, 12e9),
            "GOOG", new Fundamentals("Demo Alphabet-like Co (synthetic)", 1.6, 0.26, 0.05, 35e9, 0.20, 1.2e9, 10e9),
            "NVDA", new Fundamentals("Demo Nvidia-like Co (synthetic)", 1.0, 0.55, 0.20, 20e9, 0.45, 2.0e9, 6e9),
            "INTC", new Fundamentals("Demo Intel-like Co (synthetic)", 0.8, -0.20, -0.10, 25e9, -0.05, 4.0e9, 40e9),
            "AMD", new Fundamentals("Demo AMD-like Co (synthetic)", 1.5, 0.40, 0.25, 15e9, 0.30, 0.5e9, 3e9));

    static final Map<String, Holdings> HOLDINGS = Map.of(
            "AAPL", new Holdings(List.of(Change.NEW, Change.INCREASED, Change.INCREASED, Change.UNCHANGED, Change.REDUCED), 4.5),
            "MSFT", new Holdings(List.of(Change.INCREASED, Change.UNCHANGED, Change.UNCHANGED, Change.REDUCED), 3.2),
            "GOOG", new Holdings(List.of(Change.NEW, Change.NEW, Change.INCREASED, Change.UNCHANGED), 2.1),
            "NVDA", new Holdings(List.of(Change.INCREASED, Change.REDUCED, Change.NEW), 1.8),
            "INTC", new Holdings(List.of(Change.SOLD_OUT, Change.REDUCED, Change.REDUCED), 0.9),
            "AMD", new Holdings(List.of(Change.NEW, Change.NEW, Change.INCREASED, Change.INCREASED, Change.UNCHANGED), 3.0));

    private DemoProfiles() {
    }
}
