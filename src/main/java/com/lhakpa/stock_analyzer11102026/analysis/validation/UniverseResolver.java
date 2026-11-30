package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves a named universe (or explicit symbol list) into the set of evaluable symbols and
 * reports honest coverage: how many had data, how many had enough lookback, which were
 * excluded and why. No silent limits — the full eligible list is returned; the caller decides
 * how to batch it.
 */
public class UniverseResolver {

    /** Special "universe" values accepted in addition to {@link UniverseCatalog#STORED}. */
    public static final String STORED = "STORED";   // every symbol with bars in price_bar
    public static final String CUSTOM = "CUSTOM";   // explicit symbols passed by caller

    /** Minimum bars needed to produce at least one event + one completed window. */
    public static final int MIN_BARS_PATTERN = 60 + 63 + 1;   // warmup + max horizon
    public static final int MIN_BARS_BIAS = 60 + 63 + 1;      // scoring warmup + max horizon

    private final UniverseCatalog catalog;
    private final PriceBarStore store;

    public UniverseResolver(UniverseCatalog catalog, PriceBarStore store) {
        this.catalog = catalog;
        this.store = store;
    }

    public record Coverage(
            int totalSymbols,          // universe membership
            int withData,              // at least one stored bar in [from,to]
            int sufficientLookback,    // >= minBars stored bars
            int excluded,              // total - sufficient
            List<String> exclusionReasons,
            LocalDate dataFrom,        // earliest first-bar across the eligible set
            LocalDate dataTo           // latest last-bar
    ) { }

    public record Resolution(String universe, Coverage coverage, List<String> eligible,
                             Map<String, String> exclusions) { }

    /**
     * Resolve a universe to eligible symbols.
     * @param universe catalog name, {@link #STORED}, or {@link #CUSTOM}
     * @param custom   symbols when universe = CUSTOM (ignored otherwise)
     * @param minBars  required stored bars (use {@link #MIN_BARS_PATTERN} / {@link #MIN_BARS_BIAS})
     */
    public Resolution resolve(String universe, List<String> custom, int minBars,
                              LocalDate from, LocalDate to) {
        String name = universe == null || universe.isBlank() ? STORED : universe.trim().toUpperCase();
        List<String> members = switch (name) {
            case CUSTOM -> custom == null ? List.of() : custom.stream().distinct().sorted().toList();
            case STORED -> store.symbols();
            default -> catalog.symbols(name);   // throws on unknown — caller maps to 400
        };
        Map<String, PriceBarStore.SymbolStats> stats = store.symbolStats();

        List<String> eligible = new ArrayList<>();
        Map<String, String> exclusions = new LinkedHashMap<>();
        int withData = 0;
        LocalDate dataFrom = null, dataTo = null;
        for (String sym : members) {
            PriceBarStore.SymbolStats s = stats.get(sym);
            if (s == null || s.barCount() == 0) {
                exclusions.put(sym, "no stored bars (never ingested)");
                continue;
            }
            if (from != null && s.last() != null && s.last().isBefore(from)) {
                exclusions.put(sym, "no bars in requested range (data ends " + s.last() + ")");
                continue;
            }
            if (to != null && s.first() != null && s.first().isAfter(to)) {
                exclusions.put(sym, "no bars in requested range (data starts " + s.first() + ")");
                continue;
            }
            withData++;
            if (s.barCount() < minBars) {
                exclusions.put(sym, "insufficient history: " + s.barCount() + " bars < " + minBars);
                continue;
            }
            if (s.first() != null && (dataFrom == null || s.first().isBefore(dataFrom))) {
                dataFrom = s.first();
            }
            if (s.last() != null && (dataTo == null || s.last().isAfter(dataTo))) {
                dataTo = s.last();
            }
            eligible.add(sym);
        }
        Coverage cov = new Coverage(members.size(), withData, eligible.size(),
                members.size() - eligible.size(), exclusionSummary(exclusions), dataFrom, dataTo);
        return new Resolution(name, cov, List.copyOf(eligible), exclusions);
    }

    /** Collapse exclusion map into reason→count strings, most common first. */
    private static List<String> exclusionSummary(Map<String, String> exclusions) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        exclusions.values().forEach(r -> {
            String key = r.contains(":") ? r.substring(0, r.indexOf(':')) : r;
            counts.merge(key, 1, Integer::sum);
        });
        return counts.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .map(e -> e.getKey() + " (n=" + e.getValue() + ")")
                .toList();
    }
}
