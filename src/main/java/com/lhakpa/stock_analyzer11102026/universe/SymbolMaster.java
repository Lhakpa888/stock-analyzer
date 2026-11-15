package com.lhakpa.stock_analyzer11102026.universe;

import java.time.Instant;

/** One instrument from the daily NASDAQ Trader symbol directory (nasdaqtraded.txt). */
public record SymbolMaster(String symbol, String name, AssetType assetType, String listingExchange,
                           String marketCategory, boolean active, String source, Instant updatedAt) {

    public enum AssetType { STOCK, ETF, OTHER }

    /** NASDAQ Trader listing-exchange codes. */
    public static String exchangeName(String code) {
        return switch (code) {
            case "Q" -> "NASDAQ";
            case "N" -> "NYSE";
            case "A" -> "NYSE_AMERICAN";
            case "P" -> "NYSE_ARCA";
            case "Z" -> "CBOE_BZX";
            case "V" -> "IEX";
            case "G" -> "CBOE_EDGX";
            case "J" -> "CBOE_EDGA";
            case "K" -> "CBOE_EDGX";
            default -> code;
        };
    }
}
