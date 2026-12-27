package com.lhakpa.stock_analyzer11102026.analysis.candle;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Known-shape OHLCV sequences with independently checkable expected detections. */
class CandleEngineTest {

    static PriceBar bar(String d, double o, double h, double l, double c, long v) {
        return new PriceBar(LocalDate.parse(d), o, h, l, c, v);
    }

    /** Dateless bar for append() — the label arg is ignored, append() assigns real dates. */
    static PriceBar b(double o, double h, double l, double c, long v) {
        return new PriceBar(LocalDate.EPOCH, o, h, l, c, v);
    }

    /** 20 flat bars ending at idx-1 so detectors have a volatility/volume baseline. */
    static List<PriceBar> baseline(int n) {
        List<PriceBar> out = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 1);
        for (int i = 0; i < n; i++) {
            out.add(new PriceBar(d.plusDays(i), 100, 103, 97, 100, 1_000_000));
        }
        return out;
    }

    static List<PriceBar> append(List<PriceBar> base, PriceBar... more) {
        List<PriceBar> out = new ArrayList<>(base);
        LocalDate d = base.get(base.size() - 1).date();
        for (int i = 0; i < more.length; i++) {
            PriceBar b = more[i];
            out.add(new PriceBar(d.plusDays(i + 1), b.open(), b.high(), b.low(), b.close(), b.volume()));
        }
        return out;
    }

    // ---------- anatomy ----------

    @Test
    void anatomyMeasuresBodyShadowsRangeAndClosePosition() {
        CandleMetrics m = CandleMetrics.of(bar("2026-02-01", 100, 110, 90, 105, 1));
        assertThat(m.body()).isEqualTo(5);
        assertThat(m.upperShadow()).isEqualTo(5);
        assertThat(m.lowerShadow()).isEqualTo(10);
        assertThat(m.range()).isEqualTo(20);
        assertThat(m.bodyRatio()).isEqualTo(0.25);
        assertThat(m.closePosition()).isEqualTo(0.75);
        assertThat(m.direction()).isEqualTo(CandleMetrics.Direction.BULLISH);
    }

    @Test
    void dojiIsNeutralWhenOpenEqualsClose() {
        CandleMetrics m = CandleMetrics.of(bar("2026-02-01", 100, 110, 90, 100, 1));
        assertThat(m.direction()).isEqualTo(CandleMetrics.Direction.NEUTRAL);
        assertThat(m.bodyRatio()).isEqualTo(0);
    }

    // ---------- single-candle patterns ----------

    @Test
    void hammerDetectedOnLongLowerShadowSmallTopBody() {
        List<PriceBar> bars = append(baseline(20), b( 100, 101, 90, 100.5, 2_000_000));
        var found = CandlePatterns.at(bars, bars.size() - 1);
        assertThat(found.stream().map(CandlePatterns.PatternMatch::name)).contains("HAMMER");
    }

    @Test
    void shootingStarDetectedOnLongUpperShadow() {
        List<PriceBar> bars = append(baseline(20), b( 100, 110, 99.5, 100, 2_000_000));
        var found = CandlePatterns.at(bars, bars.size() - 1);
        assertThat(found.stream().map(CandlePatterns.PatternMatch::name)).contains("SHOOTING_STAR");
    }

    @Test
    void dojiDetectedOnTinyBody() {
        List<PriceBar> bars = append(baseline(20), b( 100, 106, 94, 100.2, 1_000_000));
        assertThat(CandlePatterns.at(bars, bars.size() - 1).stream()
                .map(CandlePatterns.PatternMatch::name)).contains("DOJI");
    }

    @Test
    void normalTrendBarTriggersNoSingleCandlePattern() {
        List<PriceBar> bars = append(baseline(20), b( 100, 106, 99, 105, 1_000_000));
        var names = CandlePatterns.at(bars, bars.size() - 1).stream()
                .map(CandlePatterns.PatternMatch::name).toList();
        assertThat(names).doesNotContain("HAMMER", "SHOOTING_STAR", "DOJI");
    }

    // ---------- two-candle patterns ----------

    @Test
    void bullishEngulfingWhenGreenBodyCoversRedBody() {
        List<PriceBar> bars = append(baseline(20),
                b( 103, 104, 97, 98, 1_200_000),   // red
                b( 97, 106, 96, 105, 3_000_000)); // green engulfing
        var found = CandlePatterns.at(bars, bars.size() - 1);
        assertThat(found.stream().map(CandlePatterns.PatternMatch::name)).contains("BULLISH_ENGULFING");
    }

    @Test
    void bearishEngulfingWhenRedBodyCoversGreenBody() {
        List<PriceBar> bars = append(baseline(20),
                b( 98, 104, 97, 103, 1_200_000),
                b( 104, 105, 95, 96, 3_000_000));
        assertThat(CandlePatterns.at(bars, bars.size() - 1).stream()
                .map(CandlePatterns.PatternMatch::name)).contains("BEARISH_ENGULFING");
    }

    @Test
    void sameDirectionBodiesAreNotEngulfing() {
        List<PriceBar> bars = append(baseline(20),
                b( 98, 104, 97, 103, 1_000_000),
                b( 97, 106, 96, 105, 1_000_000));
        assertThat(CandlePatterns.at(bars, bars.size() - 1).stream()
                .map(CandlePatterns.PatternMatch::name)).doesNotContain("BULLISH_ENGULFING");
    }

    @Test
    void piercingLineClosesAbovePriorMidpoint() {
        List<PriceBar> bars = append(baseline(20),
                b( 104, 105, 94, 95, 1_500_000),   // big red: body 104→95, mid 99.5
                b( 94.5, 102, 94, 101, 2_000_000));// opens ~prior close, closes 101 > 99.5
        assertThat(CandlePatterns.at(bars, bars.size() - 1).stream()
                .map(CandlePatterns.PatternMatch::name)).contains("PIERCING_LINE");
    }

    @Test
    void insideBarContainedInPriorRange() {
        List<PriceBar> bars = append(baseline(20),
                b( 95, 110, 90, 105, 1_500_000),
                b( 100, 104, 98, 102, 900_000));
        assertThat(CandlePatterns.at(bars, bars.size() - 1).stream()
                .map(CandlePatterns.PatternMatch::name)).contains("INSIDE_BAR");
    }

    // ---------- three-candle patterns ----------

    @Test
    void morningStarReversalDetected() {
        List<PriceBar> bars = append(baseline(20),
                b( 104, 105, 93, 94, 1_500_000),   // big red
                b( 93.5, 94.5, 92.5, 93.8, 700_000), // small star
                b( 94, 103, 93.5, 102, 2_500_000)); // big green past midpoint (99)
        assertThat(CandlePatterns.at(bars, bars.size() - 1).stream()
                .map(CandlePatterns.PatternMatch::name)).contains("MORNING_STAR");
    }

    @Test
    void threeWhiteSoldiersDetected() {
        List<PriceBar> bars = append(baseline(20),
                b( 96, 102, 95.5, 101.5, 1_500_000),
                b( 101, 106, 100.5, 105.5, 1_800_000),
                b( 105, 110, 104.5, 109.5, 2_000_000));
        assertThat(CandlePatterns.at(bars, bars.size() - 1).stream()
                .map(CandlePatterns.PatternMatch::name)).contains("THREE_WHITE_SOLDIERS");
    }

    @Test
    void threeBlackCrowsDetected() {
        List<PriceBar> bars = append(baseline(20),
                b( 109, 109.5, 104, 104.5, 1_500_000),
                b( 104, 104.5, 100, 100.5, 1_800_000),
                b( 100, 100.5, 96, 96.5, 2_000_000));
        assertThat(CandlePatterns.at(bars, bars.size() - 1).stream()
                .map(CandlePatterns.PatternMatch::name)).contains("THREE_BLACK_CROWS");
    }

    // ---------- market structure ----------

    @Test
    void swingsFindPivots() {
        // zigzag: up, down, up, down, up → pivots at indices 5,10,15
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 1);
        double[] closes = {10, 11, 12, 13, 14, 15, 14, 13, 12, 11, 10, 11, 12, 13, 14, 15, 14, 13, 12, 11, 12};
        for (int i = 0; i < closes.length; i++) {
            bars.add(new PriceBar(d.plusDays(i), closes[i], closes[i] + 0.5, closes[i] - 0.5, closes[i], 100));
        }
        List<MarketStructure.Swing> s = MarketStructure.swings(bars, 3);
        // equal highs at i=5 and i=15 are not strict pivots; only the first registers
        assertThat(s.stream().filter(MarketStructure.Swing::isHigh).map(MarketStructure.Swing::price))
                .contains(15.5);
        assertThat(s.stream().filter(x -> !x.isHigh()).map(MarketStructure.Swing::price))
                .contains(9.5).doesNotContain(10.5); // last bar is an edge, never a pivot
    }

    @Test
    void uptrendRequiresHigherHighsAndHigherLows() {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 1);
        // rising zigzag with plateaus: strict pivot highs 15→19, pivot lows 10→11
        double[] closes = {10, 13, 14, 13, 11, 13, 15, 18, 16, 12, 14, 15};
        for (int i = 0; i < closes.length; i++) {
            bars.add(new PriceBar(d.plusDays(i), closes[i], closes[i] + 1, closes[i] - 1, closes[i], 100));
        }
        MarketStructure.Structure st = MarketStructure.structure(bars, 2);
        assertThat(st.trend()).isEqualTo(MarketStructure.Trend.UPTREND);
    }

    @Test
    void levelsClusterNearbyPivots() {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 1);
        // two highs near 105 with pullback between → resistance ~105
        double[] closes = {100, 105, 101, 104.8, 101, 103, 99, 100, 99.5, 100};
        for (int i = 0; i < closes.length; i++) {
            bars.add(new PriceBar(d.plusDays(i), closes[i], closes[i] + 0.4, closes[i] - 0.4, closes[i], 100));
        }
        List<MarketStructure.Level> lv = MarketStructure.levels(bars, 1, 0.02, 8);
        assertThat(lv).isNotEmpty();
        assertThat(lv.stream().anyMatch(l -> l.isResistance() && l.touches() >= 2)).isTrue();
    }

    @Test
    void breakoutConfirmedOnCloseAboveResistance() {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 1);
        double[] closes = {100, 105, 101, 105, 101, 104, 100, 102, 101, 107}; // last closes above ~105
        for (int i = 0; i < closes.length; i++) {
            long v = i == closes.length - 1 ? 3_000_000 : 1_000_000;
            bars.add(new PriceBar(d.plusDays(i), closes[i], closes[i] + 0.5, closes[i] - 0.5, closes[i], v));
        }
        List<MarketStructure.Level> lv = MarketStructure.levels(bars, 1, 0.02, 8);
        MarketStructure.Breakout b = MarketStructure.breakout(bars, lv, 0.3, 1.2);
        assertThat(b.broken()).isTrue();
        assertThat(b.confirmed()).isTrue();
        assertThat(b.relVolume()).isGreaterThan(2.0);
    }

    @Test
    void noBreakoutWhenCloseInsideLevel() {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 1);
        double[] closes = {100, 105, 101, 105, 101, 104, 100, 102, 101, 104.5};
        for (int i = 0; i < closes.length; i++) {
            bars.add(new PriceBar(d.plusDays(i), closes[i], closes[i] + 0.5, closes[i] - 0.5, closes[i], 1_000_000));
        }
        List<MarketStructure.Level> lv = MarketStructure.levels(bars, 1, 0.02, 8);
        MarketStructure.Breakout b = MarketStructure.breakout(bars, lv, 0.3, 1.2);
        assertThat(b.broken()).isFalse();
    }

    @Test
    void pullbackDetectedNearSmaInUptrend() {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 1);
        // uptrend then retrace to rising mean
        double[] closes = {90, 92, 94, 96, 98, 100, 102, 104, 106, 108, 110, 112, 114, 116, 118, 120,
                118, 115, 112, 110, 110.5};
        for (int i = 0; i < closes.length; i++) {
            bars.add(new PriceBar(d.plusDays(i), closes[i], closes[i] + 1, closes[i] - 1, closes[i], 1_000_000));
        }
        MarketStructure.Pullback p = MarketStructure.pullback(bars, MarketStructure.Trend.UPTREND,
                MarketStructure.sma(bars, 20), MarketStructure.sma(bars, 50), List.of(), 0.05);
        assertThat(p.present()).isTrue();
        assertThat(p.uptrend()).isTrue();
        assertThat(p.levelKind()).isIn("SMA20", "SMA50");
    }

    @Test
    void levelsKeepRecentZonesWhenHistoryHasMoreClustersThanMaxLevels() {
        // 40 rising zig-zag cycles: every 8-bar cycle makes a new swing low and high ~4% above the last,
        // so the history holds far more than 12 distinct zones. The newest zone must not be crowded out.
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2023, 1, 1);
        double[] shape = {1.00, 1.03, 1.06, 1.09, 1.12, 1.09, 1.06, 1.05};
        for (int k = 0; k < 40; k++) {
            double base = 100 * Math.pow(1.04, k);
            for (double f : shape) {
                double c = base * f;
                bars.add(new PriceBar(d, c, c * 1.001, c * 0.999, c, 1_000_000));
                d = d.plusDays(1);
            }
        }
        List<MarketStructure.Swing> swings = MarketStructure.swings(bars, 3);
        LocalDate newestSwing = swings.get(swings.size() - 1).date();

        List<MarketStructure.Level> lv = MarketStructure.levels(bars, 3, 0.015, 12);

        assertThat(lv).hasSize(12);
        assertThat(lv.stream().map(MarketStructure.Level::lastTest)).contains(newestSwing);
        assertThat(lv).isSortedAccordingTo(java.util.Comparator.comparingDouble(MarketStructure.Level::price));
    }
}
