package com.lhakpa.stock_analyzer11102026.analysis.forecast;

import java.util.List;

/**
 * Rule-based directional bias over the next ~20 sessions. A weighted sum of transparent,
 * deterministic factors — NOT a price target or a prediction guarantee. Every factor reports
 * its own points so the score is fully explainable.
 */
public record DirectionalBias(
        int score,                // 0–100
        Bias bias,                // BULLISH / NEUTRAL / BEARISH
        List<Factor> factors,     // weighted breakdown
        List<String> reasons,     // strongest supporting evidence
        List<String> risks,       // strongest opposing evidence
        ExpectedRange expectedRange, // ~1σ ATR-derived band, null when bars are insufficient
        String method             // methodology version tag
) {
    public enum Bias { BULLISH, NEUTRAL, BEARISH }

    /** One weighted factor of the bias score. */
    public record Factor(String name, int points, int maxPoints, String detail) {
    }

    /**
     * Volatility-implied band around the last close, NOT a price target.
     * {@code basis} documents the derivation (ATR14 × √horizon ≈ 1σ).
     */
    public record ExpectedRange(double low, double high, int horizonDays, String basis) {
    }
}
