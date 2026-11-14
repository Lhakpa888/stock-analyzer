package com.lhakpa.stock_analyzer11102026.analysis.technical;

import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class IndicatorsTest {

    private static final double[] RSI_REFERENCE = {44.34, 44.09, 44.15, 43.61, 44.33, 44.83, 45.10, 45.42, 45.84,
            46.08, 45.89, 46.03, 45.61, 46.28, 46.28, 46.00};

    private static double[] linear(int n) {
        return IntStream.range(0, n).mapToDouble(i -> i).toArray();
    }

    @Test
    void smaIsNaNUntilWindowFilledThenAverages() {
        double[] sma = Indicators.sma(new double[]{1, 2, 3, 4, 5}, 3);
        assertThat(Double.isNaN(sma[0])).isTrue();
        assertThat(Double.isNaN(sma[1])).isTrue();
        assertThat(sma[2]).isEqualTo(2.0);
        assertThat(sma[4]).isEqualTo(4.0);
    }

    @Test
    void emaSeedsWithSmaAndAppliesSmoothing() {
        double[] ema = Indicators.ema(new double[]{1, 2, 3, 4, 5}, 3);
        assertThat(ema[2]).isEqualTo(2.0);
        assertThat(ema[3]).isCloseTo(3.0, within(1e-12));
        assertThat(ema[4]).isCloseTo(4.0, within(1e-12));
    }

    @Test
    void emaOfLinearSeriesLagsByHalfWindow() {
        double[] ema = Indicators.ema(linear(60), 12);
        assertThat(ema[59]).isCloseTo(59 - 5.5, within(1e-9));
    }

    @Test
    void rsiMatchesWilderReferenceCalculation() {
        double[] rsi = Indicators.rsi(RSI_REFERENCE, 14);
        assertThat(Double.isNaN(rsi[13])).isTrue();
        assertThat(rsi[14]).isCloseTo(70.464, within(0.01));
        assertThat(rsi[15]).isCloseTo(66.250, within(0.01));
    }

    @Test
    void rsiIs100WhenPriceOnlyRises() {
        double[] rsi = Indicators.rsi(linear(30), 14);
        assertThat(rsi[29]).isEqualTo(100.0);
    }

    @Test
    void macdOfLinearSeriesConvergesToEmaLagDifference() {
        Indicators.Macd macd = Indicators.macd(linear(80), 12, 26, 9);
        assertThat(Double.isNaN(macd.macd()[24])).isTrue();
        assertThat(macd.macd()[25]).isCloseTo(7.0, within(1e-9));
        assertThat(macd.signal()[33]).isCloseTo(7.0, within(1e-9));
        assertThat(macd.histogram()[79]).isCloseTo(0.0, within(1e-9));
    }

    @Test
    void trueRangeIncludesGapFromPreviousClose() {
        double[] high = {11, 15};
        double[] low = {9, 12};
        double[] close = {10, 14};
        double[] tr = Indicators.trueRange(high, low, close);
        assertThat(tr[0]).isEqualTo(2.0);
        assertThat(tr[1]).isEqualTo(5.0);
    }

    @Test
    void atrOfConstantRangeEqualsRange() {
        int n = 40;
        double[] high = new double[n];
        double[] low = new double[n];
        double[] close = new double[n];
        for (int i = 0; i < n; i++) {
            high[i] = 102;
            low[i] = 100;
            close[i] = 101;
        }
        double[] atr = Indicators.atr(high, low, close, 14);
        assertThat(Double.isNaN(atr[12])).isTrue();
        assertThat(atr[13]).isEqualTo(2.0);
        assertThat(atr[39]).isCloseTo(2.0, within(1e-12));
    }

    @Test
    void relativeVolumeComparesLastBarToPriorAverage() {
        double[] volume = {100, 100, 100, 100, 300};
        assertThat(Indicators.relativeVolume(volume, 4)).isEqualTo(3.0);
        assertThat(Double.isNaN(Indicators.relativeVolume(volume, 5))).isTrue();
    }

    @Test
    void rollingVwapWeightsTypicalPriceByVolume() {
        double[] high = {12, 22};
        double[] low = {8, 18};
        double[] close = {10, 20};
        double[] volume = {100, 300};
        assertThat(Indicators.rollingVwap(high, low, close, volume, 2)).isCloseTo(17.5, within(1e-12));
    }

    @Test
    void percentChangeOverLookback() {
        double[] c = {100, 110, 120, 150};
        assertThat(Indicators.percentChange(c, 3)).isCloseTo(50.0, within(1e-12));
        assertThat(Double.isNaN(Indicators.percentChange(c, 4))).isTrue();
    }

    @Test
    void highestAndLowestOverTrailingWindowExcludingOffset() {
        double[] v = {5, 9, 3, 7, 4};
        assertThat(Indicators.highest(v, 3, 0)).isEqualTo(7.0);
        assertThat(Indicators.highest(v, 3, 1)).isEqualTo(9.0);
        assertThat(Indicators.lowest(v, 5, 0)).isEqualTo(3.0);
    }

    @Test
    void realizedVolatilityIsZeroForConstantReturns() {
        double[] c = IntStream.range(0, 30).mapToDouble(i -> 100 * Math.pow(1.01, i)).toArray();
        assertThat(Indicators.realizedVolatilityPct(c, 20, 252)).isCloseTo(0.0, within(1e-9));
    }
}
