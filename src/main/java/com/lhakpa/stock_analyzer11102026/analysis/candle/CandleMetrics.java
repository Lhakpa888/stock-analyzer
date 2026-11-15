package com.lhakpa.stock_analyzer11102026.analysis.candle;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

/** Per-bar anatomy: body, shadows, range, ratios and body direction. Pure geometry, no opinion. */
public record CandleMetrics(double open, double high, double low, double close,
                            double body, double upperShadow, double lowerShadow, double range,
                            double bodyRatio, double closePosition, Direction direction) {

    public enum Direction { BULLISH, BEARISH, NEUTRAL }

    public static CandleMetrics of(PriceBar b) {
        double body = Math.abs(b.close() - b.open());
        double range = b.high() - b.low();
        double upper = b.high() - Math.max(b.open(), b.close());
        double lower = Math.min(b.open(), b.close()) - b.low();
        double bodyRatio = range > 0 ? body / range : 0;
        double closePos = range > 0 ? (b.close() - b.low()) / range : 0.5;
        Direction dir = Math.abs(b.close() - b.open()) < 1e-9 ? Direction.NEUTRAL
                : b.close() > b.open() ? Direction.BULLISH : Direction.BEARISH;
        return new CandleMetrics(b.open(), b.high(), b.low(), b.close(), body, upper, lower, range,
                bodyRatio, closePos, dir);
    }

    /** Average candle range over the window ending at {@code endExclusive}. */
    public static double avgRange(java.util.List<PriceBar> bars, int endExclusive, int window) {
        int lo = Math.max(0, endExclusive - window);
        if (lo >= endExclusive) {
            return 0;
        }
        double sum = 0;
        for (int i = lo; i < endExclusive; i++) {
            sum += bars.get(i).high() - bars.get(i).low();
        }
        return sum / (endExclusive - lo);
    }

    /** Average volume over the window ending at {@code endExclusive}; 0 when unavailable. */
    public static double avgVolume(java.util.List<PriceBar> bars, int endExclusive, int window) {
        int lo = Math.max(0, endExclusive - window);
        if (lo >= endExclusive) {
            return 0;
        }
        double sum = 0;
        for (int i = lo; i < endExclusive; i++) {
            sum += bars.get(i).volume();
        }
        return sum / (endExclusive - lo);
    }
}
