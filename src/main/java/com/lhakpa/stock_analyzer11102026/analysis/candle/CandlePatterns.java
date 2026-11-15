package com.lhakpa.stock_analyzer11102026.analysis.candle;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic candlestick-pattern detectors over ascending OHLCV bars. Thresholds use the
 * average candle range of the prior {@value #BASELINE} bars so "large" and "small" scale to the
 * instrument's own volatility — never hardcoded point sizes. Detectors return geometry only;
 * trend/volume/context interpretation belongs to {@link CandleAnalysisService}.
 */
public final class CandlePatterns {

    /** Baseline window for average-range scaling. */
    public static final int BASELINE = 14;

    public record PatternMatch(LocalDate date, String name, Direction direction,
                               double strength, String measurements) {
        public enum Direction { BULLISH, BEARISH, NEUTRAL }
    }

    private CandlePatterns() { }

    /** All patterns whose final candle is at index {@code i} ({@code bars} ascending). */
    public static List<PatternMatch> at(List<PriceBar> bars, int i) {
        List<PatternMatch> out = new ArrayList<>();
        if (i < 0 || i >= bars.size()) {
            return out;
        }
        CandleMetrics c = CandleMetrics.of(bars.get(i));
        double base = CandleMetrics.avgRange(bars, i, BASELINE);
        double avgVol = CandleMetrics.avgVolume(bars, i, BASELINE);
        PriceBar cur = bars.get(i);
        CandleMetrics prev = i > 0 ? CandleMetrics.of(bars.get(i - 1)) : null;

        // --- single-candle ---
        hammer(bars.get(i).date(), c, base).ifPresent(out::add);
        shootingStar(bars.get(i).date(), c, base).ifPresent(out::add);
        doji(bars.get(i).date(), c, base).ifPresent(out::add);
        spinningTop(bars.get(i).date(), c, base).ifPresent(out::add);

        // --- two-candle ---
        if (prev != null) {
            engulfing(cur.date(), prev, c, base, avgVol, cur.volume()).ifPresent(out::add);
            piercingLine(cur.date(), prev, c, base).ifPresent(out::add);
            darkCloudCover(cur.date(), prev, c, base).ifPresent(out::add);
            insideBar(cur.date(), prev, cur).ifPresent(out::add);
            harami(cur.date(), prev, c, base).ifPresent(out::add);
        }

        // --- three-candle ---
        if (i >= 2) {
            morningEveningStar(bars, i, base).ifPresent(out::add);
            threeSoldiersCrows(bars, i, base).ifPresent(out::add);
        }
        return out;
    }

    /** All pattern instances across the series (every completed bar index). */
    public static List<PatternMatch> scan(List<PriceBar> bars) {
        List<PatternMatch> out = new ArrayList<>();
        for (int i = 0; i < bars.size(); i++) {
            out.addAll(at(bars, i));
        }
        return out;
    }

    /** Hammer: small body near the top, lower shadow ≥ 2× body, minimal upper shadow, decent range. */
    static java.util.Optional<PatternMatch> hammer(LocalDate d, CandleMetrics c, double base) {
        if (c.range() <= 0 || base <= 0) {
            return java.util.Optional.empty();
        }
        boolean smallBody = c.body() <= 0.35 * c.range();
        boolean longLower = c.lowerShadow() >= 2 * c.body() && c.lowerShadow() >= 0.55 * c.range();
        boolean tinyUpper = c.upperShadow() <= 0.15 * c.range();
        boolean sizable = c.range() >= 0.5 * base;
        if (smallBody && longLower && tinyUpper && sizable) {
            return java.util.Optional.of(new PatternMatch(d, "HAMMER",
                    PatternMatch.Direction.BULLISH, score(c.lowerShadow() / c.range(), 0.55),
                    fmt("body=%.0f%% lowerShadow=%.0f%% of range", c.bodyRatio() * 100,
                            c.lowerShadow() / c.range() * 100)));
        }
        return java.util.Optional.empty();
    }

    /** Shooting star: hammer geometry inverted — small body near the low, long upper shadow. */
    static java.util.Optional<PatternMatch> shootingStar(LocalDate d, CandleMetrics c, double base) {
        if (c.range() <= 0 || base <= 0) {
            return java.util.Optional.empty();
        }
        boolean smallBody = c.body() <= 0.35 * c.range();
        boolean longUpper = c.upperShadow() >= 2 * c.body() && c.upperShadow() >= 0.55 * c.range();
        boolean tinyLower = c.lowerShadow() <= 0.15 * c.range();
        boolean sizable = c.range() >= 0.5 * base;
        if (smallBody && longUpper && tinyLower && sizable) {
            return java.util.Optional.of(new PatternMatch(d, "SHOOTING_STAR",
                    PatternMatch.Direction.BEARISH, score(c.upperShadow() / c.range(), 0.55),
                    fmt("body=%.0f%% upperShadow=%.0f%% of range", c.bodyRatio() * 100,
                            c.upperShadow() / c.range() * 100)));
        }
        return java.util.Optional.empty();
    }

    /** Doji: body ≤ 10% of range on a non-trivial candle. */
    static java.util.Optional<PatternMatch> doji(LocalDate d, CandleMetrics c, double base) {
        if (c.range() <= 0 || base <= 0 || c.range() < 0.4 * base) {
            return java.util.Optional.empty();
        }
        if (c.bodyRatio() <= 0.1) {
            return java.util.Optional.of(new PatternMatch(d, "DOJI", PatternMatch.Direction.NEUTRAL,
                    score(1 - c.bodyRatio() / 0.1, 0), fmt("body=%.1f%% of range", c.bodyRatio() * 100)));
        }
        return java.util.Optional.empty();
    }

    /** Spinning top: small body with both shadows larger than body. */
    static java.util.Optional<PatternMatch> spinningTop(LocalDate d, CandleMetrics c, double base) {
        if (c.range() <= 0 || base <= 0 || c.range() < 0.4 * base || c.bodyRatio() > 0.1) {
            return java.util.Optional.empty();
        }
        if (c.bodyRatio() <= 0.3 && c.upperShadow() > c.body() && c.lowerShadow() > c.body()) {
            return java.util.Optional.of(new PatternMatch(d, "SPINNING_TOP",
                    PatternMatch.Direction.NEUTRAL, 0.5,
                    fmt("body=%.0f%% shadows=%.0f%%/%.0f%%", c.bodyRatio() * 100,
                            c.upperShadow() / c.range() * 100, c.lowerShadow() / c.range() * 100)));
        }
        return java.util.Optional.empty();
    }

    /** Engulfing: current body fully covers prior body; direction = current bar direction. */
    static java.util.Optional<PatternMatch> engulfing(LocalDate d, CandleMetrics prev, CandleMetrics cur,
                                                      double base, double avgVol, long vol) {
        if (cur.body() <= 0 || prev.body() <= 0 || base <= 0) {
            return java.util.Optional.empty();
        }
        boolean covers = Math.min(cur.open(), cur.close()) <= Math.min(prev.open(), prev.close())
                && Math.max(cur.open(), cur.close()) >= Math.max(prev.open(), prev.close());
        boolean opposite = cur.direction() != prev.direction()
                && cur.direction() != CandleMetrics.Direction.NEUTRAL
                && prev.direction() != CandleMetrics.Direction.NEUTRAL;
        boolean sizable = cur.body() >= 0.6 * base;
        if (!covers || !opposite || !sizable) {
            return java.util.Optional.empty();
        }
        double volRatio = avgVol > 0 ? vol / avgVol : 1;
        var dir = cur.direction() == CandleMetrics.Direction.BULLISH
                ? PatternMatch.Direction.BULLISH : PatternMatch.Direction.BEARISH;
        String name = dir == PatternMatch.Direction.BULLISH ? "BULLISH_ENGULFING" : "BEARISH_ENGULFING";
        return java.util.Optional.of(new PatternMatch(d, name, dir,
                score(cur.body() / Math.max(prev.body(), 1e-9) / 1.5, 0)
                        * (volRatio >= 1.3 ? 1.1 : volRatio >= 0.9 ? 1.0 : 0.8),
                fmt("engulf=%.1f× vol=%.1f×", cur.body() / Math.max(prev.body(), 1e-9), volRatio)));
    }

    /** Piercing line: bearish candle then bullish candle closing above prior midpoint but below its open. */
    static java.util.Optional<PatternMatch> piercingLine(LocalDate d, CandleMetrics prev, CandleMetrics cur,
                                                         double base) {
        if (base <= 0 || prev.direction() != CandleMetrics.Direction.BEARISH
                || cur.direction() != CandleMetrics.Direction.BULLISH) {
            return java.util.Optional.empty();
        }
        double mid = (prev.open() + prev.close()) / 2;
        boolean opensBelow = cur.open() <= prev.close() + 0.1 * prev.body();
        boolean pierces = cur.close() > mid && cur.close() < prev.open();
        boolean sizable = cur.body() >= 0.5 * base && prev.body() >= 0.5 * base;
        if (opensBelow && pierces && sizable) {
            double depth = (cur.close() - mid) / Math.max(prev.body() / 2, 1e-9);
            return java.util.Optional.of(new PatternMatch(d, "PIERCING_LINE",
                    PatternMatch.Direction.BULLISH, score(depth, 0),
                    fmt("close %.1f%% into prior body", 50 + depth * 50)));
        }
        return java.util.Optional.empty();
    }

    /** Dark cloud cover: mirror of piercing — bearish candle closing below prior bullish midpoint. */
    static java.util.Optional<PatternMatch> darkCloudCover(LocalDate d, CandleMetrics prev,
                                                           CandleMetrics cur, double base) {
        if (base <= 0 || prev.direction() != CandleMetrics.Direction.BULLISH
                || cur.direction() != CandleMetrics.Direction.BEARISH) {
            return java.util.Optional.empty();
        }
        double mid = (prev.open() + prev.close()) / 2;
        boolean opensAbove = cur.open() >= prev.close() - 0.1 * prev.body();
        boolean pierces = cur.close() < mid && cur.close() > prev.open();
        boolean sizable = cur.body() >= 0.5 * base && prev.body() >= 0.5 * base;
        if (opensAbove && pierces && sizable) {
            double depth = (mid - cur.close()) / Math.max(prev.body() / 2, 1e-9);
            return java.util.Optional.of(new PatternMatch(d, "DARK_CLOUD_COVER",
                    PatternMatch.Direction.BEARISH, score(depth, 0),
                    fmt("close %.1f%% into prior body", 50 + depth * 50)));
        }
        return java.util.Optional.empty();
    }

    /** Inside bar: current range entirely within prior range. */
    static java.util.Optional<PatternMatch> insideBar(LocalDate d, CandleMetrics prev, PriceBar cur) {
        if (cur.high() <= prev.high() && cur.low() >= prev.low()) {
            return java.util.Optional.of(new PatternMatch(d, "INSIDE_BAR",
                    PatternMatch.Direction.NEUTRAL, 0.5,
                    fmt("range %.2f-%.2f inside %.2f-%.2f", cur.low(), cur.high(),
                            prev.low(), prev.high())));
        }
        return java.util.Optional.empty();
    }

    /** Harami: current body inside prior body, decent prior body, small current body. */
    static java.util.Optional<PatternMatch> harami(LocalDate d, CandleMetrics prev, CandleMetrics cur,
                                                   double base) {
        if (base <= 0 || prev.body() < 0.5 * base) {
            return java.util.Optional.empty();
        }
        boolean inside = Math.min(cur.open(), cur.close()) > Math.min(prev.open(), prev.close())
                && Math.max(cur.open(), cur.close()) < Math.max(prev.open(), prev.close());
        boolean small = cur.body() <= 0.6 * prev.body();
        if (inside && small) {
            var dir = prev.direction() == CandleMetrics.Direction.BEARISH
                    ? PatternMatch.Direction.BULLISH : PatternMatch.Direction.BEARISH;
            // harami is a pause, direction marks the reversal it *could* signal
            return java.util.Optional.of(new PatternMatch(d,
                    dir == PatternMatch.Direction.BULLISH ? "BULLISH_HARAMI" : "BEARISH_HARAMI", dir, 0.5,
                    fmt("body %.0f%% of prior", cur.body() / Math.max(prev.body(), 1e-9) * 100)));
        }
        return java.util.Optional.empty();
    }

    /** Morning/evening star: big candle → small star candle (gap in direction) → big reversal candle. */
    static java.util.Optional<PatternMatch> morningEveningStar(List<PriceBar> bars, int i, double base) {
        if (base <= 0) {
            return java.util.Optional.empty();
        }
        CandleMetrics a = CandleMetrics.of(bars.get(i - 2));
        CandleMetrics star = CandleMetrics.of(bars.get(i - 1));
        CandleMetrics c = CandleMetrics.of(bars.get(i));
        boolean smallStar = star.body() <= 0.3 * Math.max(a.body(), base) && star.bodyRatio() <= 0.4;
        if (!smallStar) {
            return java.util.Optional.empty();
        }
        // morning star: bearish → star → bullish closing past midpoint of first body
        if (a.direction() == CandleMetrics.Direction.BEARISH && a.body() >= 0.6 * base
                && c.direction() == CandleMetrics.Direction.BULLISH && c.body() >= 0.6 * base
                && c.close() > (a.open() + a.close()) / 2) {
            return java.util.Optional.of(new PatternMatch(bars.get(i).date(), "MORNING_STAR",
                    PatternMatch.Direction.BULLISH, 0.75,
                    fmt("starBody=%.1f%% reversal past midpoint", star.bodyRatio() * 100)));
        }
        // evening star: bullish → star → bearish closing past midpoint of first body
        if (a.direction() == CandleMetrics.Direction.BULLISH && a.body() >= 0.6 * base
                && c.direction() == CandleMetrics.Direction.BEARISH && c.body() >= 0.6 * base
                && c.close() < (a.open() + a.close()) / 2) {
            return java.util.Optional.of(new PatternMatch(bars.get(i).date(), "EVENING_STAR",
                    PatternMatch.Direction.BEARISH, 0.75,
                    fmt("starBody=%.1f%% reversal past midpoint", star.bodyRatio() * 100)));
        }
        return java.util.Optional.empty();
    }

    /** Three white soldiers / three black crows: three consecutive strong same-direction bars. */
    static java.util.Optional<PatternMatch> threeSoldiersCrows(List<PriceBar> bars, int i, double base) {
        if (base <= 0) {
            return java.util.Optional.empty();
        }
        CandleMetrics m1 = CandleMetrics.of(bars.get(i - 2));
        CandleMetrics m2 = CandleMetrics.of(bars.get(i - 1));
        CandleMetrics m3 = CandleMetrics.of(bars.get(i));
        boolean allBull = m1.direction() == CandleMetrics.Direction.BULLISH
                && m2.direction() == CandleMetrics.Direction.BULLISH
                && m3.direction() == CandleMetrics.Direction.BULLISH;
        boolean allBear = m1.direction() == CandleMetrics.Direction.BEARISH
                && m2.direction() == CandleMetrics.Direction.BEARISH
                && m3.direction() == CandleMetrics.Direction.BEARISH;
        if (!allBull && !allBear) {
            return java.util.Optional.empty();
        }
        List<CandleMetrics> trio = List.of(m1, m2, m3);
        boolean strong = trio.stream().allMatch(m -> m.bodyRatio() >= 0.6 && m.body() >= 0.4 * base);
        boolean marching = allBull
                ? (bars.get(i - 1).open() > bars.get(i - 2).open() && bars.get(i).open() > bars.get(i - 1).open()
                   && bars.get(i - 1).close() > bars.get(i - 2).close() && bars.get(i).close() > bars.get(i - 1).close())
                : (bars.get(i - 1).open() < bars.get(i - 2).open() && bars.get(i).open() < bars.get(i - 1).open()
                   && bars.get(i - 1).close() < bars.get(i - 2).close() && bars.get(i).close() < bars.get(i - 1).close());
        if (strong && marching) {
            return java.util.Optional.of(new PatternMatch(bars.get(i).date(),
                    allBull ? "THREE_WHITE_SOLDIERS" : "THREE_BLACK_CROWS",
                    allBull ? PatternMatch.Direction.BULLISH : PatternMatch.Direction.BEARISH, 0.8,
                    "three consecutive strong same-direction bars"));
        }
        return java.util.Optional.empty();
    }

    private static double score(double v, double floor) {
        return Math.min(1.0, Math.max(floor, v));
    }

    private static String fmt(String f, Object... a) {
        return String.format(java.util.Locale.ROOT, f, a);
    }
}
