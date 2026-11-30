package com.lhakpa.stock_analyzer11102026.analysis.validation;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One persisted directional-bias reconstruction at a sampled historical date.
 * The dev/OOS decision is made by the scan phase (which alone knows the symbol's
 * chronological sample count) and stored in {@link #oos} — the aggregation phase
 * never re-derives chronology from an unordered stream.
 */
public record ValidationSample(
        String symbol,
        LocalDate date,
        int seq,                        // chronological order within the symbol
        int score,                      // 0..100 full six-factor score
        boolean oos,                    // true = out-of-sample segment
        Map<String, int[]> factors,     // factor name -> [points, maxPoints]
        Double[] fwd,                   // forward returns at 5/21/63 (pct)
        Double[] mae,                   // downside MAE at 5/21/63 (pct)
        Double[] bench                  // benchmark forwards at 5/21/63 (pct)
) {
    /** "Name=points/max;..." serialization for the factors column. */
    public String packedFactors() {
        StringBuilder sb = new StringBuilder();
        factors.forEach((k, v) -> {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(k).append('=').append(v[0]).append('/').append(v[1]);
        });
        return sb.toString();
    }

    public static Map<String, int[]> unpackFactors(String packed) {
        Map<String, int[]> out = new LinkedHashMap<>();
        if (packed == null || packed.isBlank()) {
            return out;
        }
        for (String pair : packed.split(";")) {
            int eq = pair.indexOf('=');
            int slash = pair.indexOf('/');
            if (eq > 0 && slash > eq) {
                out.put(pair.substring(0, eq),
                        new int[]{Integer.parseInt(pair.substring(eq + 1, slash)),
                                Integer.parseInt(pair.substring(slash + 1))});
            }
        }
        return out;
    }
}
