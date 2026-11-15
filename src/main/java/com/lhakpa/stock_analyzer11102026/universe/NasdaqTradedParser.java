package com.lhakpa.stock_analyzer11102026.universe;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parses the official NASDAQ Trader symbol directory (nasdaqtraded.txt). Pipe-delimited, one row per
 * symbol: Nasdaq Traded|Symbol|Security Name|Listing Exchange|Market Category|ETF|Round Lot Size|
 * Test Issue|Financial Status|CQS Symbol|NASDAQ Symbol|NextShares. Ends with a "File Creation Time"
 * trailer. Documented classification: ETF flag → ETF; non-ETF → STOCK; test issues are excluded.
 */
public final class NasdaqTradedParser {

    public static final String SOURCE = "nasdaqtrader.txt";

    public record Result(List<SymbolMaster> symbols, int rowsRead, int testIssuesSkipped) { }

    private NasdaqTradedParser() { }

    public static Result parse(String content, Instant updatedAt) {
        List<SymbolMaster> out = new ArrayList<>();
        int rows = 0;
        int tests = 0;
        for (String line : content.split("\r?\n")) {
            if (line.isBlank() || line.startsWith("Nasdaq Traded|") || line.startsWith("File Creation Time")) {
                continue;
            }
            String[] f = line.split("\\|", -1);
            if (f.length < 12) {
                continue;
            }
            rows++;
            String symbol = f[1].trim().toUpperCase(Locale.ROOT);
            if (symbol.isEmpty()) {
                continue;
            }
            if ("Y".equalsIgnoreCase(f[7].trim())) { // test issue — not a tradable instrument
                tests++;
                continue;
            }
            SymbolMaster.AssetType type = "Y".equalsIgnoreCase(f[5].trim())
                    ? SymbolMaster.AssetType.ETF : SymbolMaster.AssetType.STOCK;
            // "Nasdaq Traded" flag N = listed elsewhere, not traded through Nasdaq systems; keep but inactive
            boolean traded = "Y".equalsIgnoreCase(f[0].trim());
            out.add(new SymbolMaster(symbol, f[2].trim(), type, f[3].trim(), f[4].trim(),
                    traded, SOURCE, updatedAt));
        }
        return new Result(List.copyOf(out), rows, tests);
    }
}
