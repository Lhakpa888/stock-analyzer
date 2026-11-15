package com.lhakpa.stock_analyzer11102026.universe;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Named universe resolution over the stored symbol master + index constituents.
 * Stored universes are cheap to enumerate (no API calls); {@code ALPACA_LIQUID} is the legacy
 * dynamic provider and stays outside this catalog.
 */
public class UniverseCatalog {

    public static final String ALPACA_LIQUID = "ALPACA_LIQUID";
    public static final String SP500 = "SP500";
    public static final String NASDAQ100 = "NASDAQ100";
    public static final String NASDAQ_ALL = "NASDAQ_ALL";
    public static final String NASDAQ_ETFS = "NASDAQ_ETFS";
    public static final String ETFS = "ETFS";
    public static final String ALL = "ALL";

    /** Stored (non-dynamic) universe names. */
    public static final Set<String> STORED = Set.of(SP500, NASDAQ100, NASDAQ_ALL, NASDAQ_ETFS, ETFS, ALL);

    private final SymbolMasterStore store;

    public UniverseCatalog(SymbolMasterStore store) {
        this.store = store;
    }

    public boolean isStored(String name) {
        return STORED.contains(normalize(name));
    }

    /** Symbols of a stored universe, deduplicated, alphabetical. Throws for unknown names. */
    public List<String> symbols(String name) {
        return switch (normalize(name)) {
            case SP500, NASDAQ100 -> store.indexSymbols(normalize(name));
            case NASDAQ_ALL -> store.nasdaqListed(SymbolMaster.AssetType.STOCK);
            case NASDAQ_ETFS -> store.nasdaqListed(SymbolMaster.AssetType.ETF);
            case ETFS -> store.symbolsByType(SymbolMaster.AssetType.ETF);
            case ALL -> {
                LinkedHashSet<String> both = new LinkedHashSet<>(store.symbolsByType(SymbolMaster.AssetType.STOCK));
                both.addAll(store.symbolsByType(SymbolMaster.AssetType.ETF));
                yield both.stream().sorted().toList();
            }
            default -> throw new IllegalArgumentException("Unknown stored universe: " + name
                    + " (stored: " + STORED + ", dynamic: " + ALPACA_LIQUID + ")");
        };
    }

    /** Symbol count without materializing the list. */
    public int count(String name) {
        return switch (normalize(name)) {
            case SP500, NASDAQ100 -> store.indexCount(normalize(name));
            case NASDAQ_ALL -> store.count(
                    "WHERE listing_exchange = 'Q' AND asset_type = 'STOCK' AND active = true");
            case NASDAQ_ETFS -> store.count(
                    "WHERE listing_exchange = 'Q' AND asset_type = 'ETF' AND active = true");
            case ETFS -> store.count("WHERE asset_type = 'ETF' AND active = true");
            case ALL -> store.count("WHERE asset_type IN ('STOCK','ETF') AND active = true");
            default -> 0;
        };
    }

    private String normalize(String name) {
        return name == null ? "" : name.trim().toUpperCase(java.util.Locale.ROOT);
    }
}
