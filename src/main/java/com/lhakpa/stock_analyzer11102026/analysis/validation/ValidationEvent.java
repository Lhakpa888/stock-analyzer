package com.lhakpa.stock_analyzer11102026.analysis.validation;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One persisted pattern observation (or a sampled baseline observation when
 * {@link #pattern} is {@link #BASELINE}). Per-horizon arrays are index-aligned with
 * {@link PatternStudyService#HORIZON_LABELS}; {@code null} = window unavailable.
 * Rows are emitted by the per-symbol scan phase and consumed by the aggregation phase —
 * this seam is what makes validation jobs resumable without re-scanning completed symbols.
 */
public record ValidationEvent(
        String symbol,
        LocalDate date,
        String pattern,                 // detector name or BASELINE pseudo-pattern
        String direction,               // BULLISH | BEARISH | NEUTRAL
        String matchKey,                // cheap matched-baseline cell: regime|vol|sma
        Map<String, String> ctx,        // richer context dims (events only; empty for baseline)
        Double[] fwd,                   // actual close-to-close forward returns (pct)
        Double[] mae,                   // direction-aware max adverse excursion (pct)
        Double[] bench                  // time-aligned benchmark forward returns (pct)
) {
    public static final String BASELINE = "*BASELINE*";

    /** Compact "dim=bucket;dim=bucket" serialization for the ctx column. */
    public String packedCtx() {
        StringBuilder sb = new StringBuilder();
        ctx.forEach((k, v) -> {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(k).append('=').append(v);
        });
        return sb.toString();
    }

    public static Map<String, String> unpackCtx(String packed) {
        Map<String, String> out = new LinkedHashMap<>();
        if (packed == null || packed.isBlank()) {
            return out;
        }
        for (String pair : packed.split(";")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                out.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        return out;
    }
}
