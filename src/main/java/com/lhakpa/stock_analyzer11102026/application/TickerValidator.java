package com.lhakpa.stock_analyzer11102026.application;

import java.util.Locale;
import java.util.regex.Pattern;

/** U.S. ticker syntax: 1–5 letters with an optional class suffix (e.g. BRK.B, BF-B). */
public final class TickerValidator {

    private static final Pattern TICKER = Pattern.compile("^[A-Z]{1,5}([.-][A-Z]{1,2})?$");

    private TickerValidator() {
    }

    public static String normalize(String raw) {
        if (raw == null) {
            throw new InvalidTickerException("Ticker is required");
        }
        String t = raw.trim().toUpperCase(Locale.ROOT);
        if (!TICKER.matcher(t).matches()) {
            throw new InvalidTickerException("Invalid ticker symbol: must be 1–5 letters with optional .X or -X class suffix");
        }
        return t;
    }
}
