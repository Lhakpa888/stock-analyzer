package com.lhakpa.stock_analyzer11102026.analysis.market;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Breadth over every stock in the price-history store, excluding benchmark ETFs. The universe is whatever has been
 * ingested from Alpaca; it is labelled as such and is not index membership.
 */
public class MarketBreadthService {

    /** Calendar-day window loaded before {@code asOf}: comfortably more than 252 sessions. */
    private static final int WINDOW_DAYS = 400;

    private final PriceBarStore store;
    private final Set<String> excluded;
    private final MarketBreadthCalculator calculator;

    public MarketBreadthService(PriceBarStore store, List<String> excludedSymbols, MarketBreadthCalculator calculator) {
        this.store = store;
        this.excluded = excludedSymbols.stream().map(s -> s.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        this.calculator = calculator;
    }

    public MarketBreadth breadth(LocalDate asOf) {
        LocalDate end = asOf != null ? asOf : store.latestTradeDate().orElse(null);
        if (end == null) {
            MarketBreadth empty = calculator.compute(Map.of(), null, label(0));
            return withNote(empty, "No stored price history: run price ingestion (POST /api/v1/ingestion/runs) first");
        }
        Map<String, List<PriceBar>> all = store.loadAll(end.minusDays(WINDOW_DAYS), end);
        excluded.forEach(all::remove);
        return calculator.compute(all, end, label(all.size()));
    }

    private static String label(int n) {
        return "Alpaca stored universe: " + n + " ingested stocks, benchmarks excluded (not S&P 500 membership)";
    }

    private static MarketBreadth withNote(MarketBreadth b, String note) {
        List<String> notes = new ArrayList<>(b.notes());
        notes.add(note);
        return new MarketBreadth(b.asOf(), b.universeLabel(), b.universeSize(), b.measured(), b.excludedNoBarOnDate(),
                b.advancers(), b.decliners(), b.unchanged(), b.advanceDeclineRatio(), b.sma50Eligible(),
                b.pctAboveSma50(), b.sma200Eligible(), b.pctAboveSma200(), b.highLowEligible(), b.newHighs52w(),
                b.newLows52w(), notes);
    }
}
