package com.lhakpa.stock_analyzer11102026.analysis.technical;

import java.util.Arrays;

/**
 * Pure technical-indicator functions. Arrays are oldest-first; undefined positions are {@link Double#NaN}.
 */
public final class Indicators {

    private Indicators() {
    }

    public record Macd(double[] macd, double[] signal, double[] histogram) {
    }

    private static double[] nanArray(int n) {
        double[] r = new double[n];
        Arrays.fill(r, Double.NaN);
        return r;
    }

    public static double[] sma(double[] v, int n) {
        double[] r = nanArray(v.length);
        double sum = 0;
        for (int i = 0; i < v.length; i++) {
            sum += v[i];
            if (i >= n) {
                sum -= v[i - n];
            }
            if (i >= n - 1) {
                r[i] = sum / n;
            }
        }
        return r;
    }

    /** EMA seeded with the SMA of the first {@code n} defined values; leading NaN values are skipped. */
    public static double[] ema(double[] v, int n) {
        double[] r = nanArray(v.length);
        int start = 0;
        while (start < v.length && Double.isNaN(v[start])) {
            start++;
        }
        int seedIdx = start + n - 1;
        if (seedIdx >= v.length) {
            return r;
        }
        double sum = 0;
        for (int i = start; i <= seedIdx; i++) {
            sum += v[i];
        }
        r[seedIdx] = sum / n;
        double k = 2.0 / (n + 1);
        for (int i = seedIdx + 1; i < v.length; i++) {
            r[i] = v[i] * k + r[i - 1] * (1 - k);
        }
        return r;
    }

    /** Wilder RSI. */
    public static double[] rsi(double[] close, int n) {
        double[] r = nanArray(close.length);
        if (close.length <= n) {
            return r;
        }
        double gain = 0;
        double loss = 0;
        for (int i = 1; i <= n; i++) {
            double ch = close[i] - close[i - 1];
            gain += Math.max(ch, 0);
            loss += Math.max(-ch, 0);
        }
        double avgGain = gain / n;
        double avgLoss = loss / n;
        r[n] = rsiValue(avgGain, avgLoss);
        for (int i = n + 1; i < close.length; i++) {
            double ch = close[i] - close[i - 1];
            avgGain = (avgGain * (n - 1) + Math.max(ch, 0)) / n;
            avgLoss = (avgLoss * (n - 1) + Math.max(-ch, 0)) / n;
            r[i] = rsiValue(avgGain, avgLoss);
        }
        return r;
    }

    private static double rsiValue(double avgGain, double avgLoss) {
        if (avgLoss == 0) {
            return avgGain == 0 ? 50.0 : 100.0;
        }
        return 100.0 - 100.0 / (1.0 + avgGain / avgLoss);
    }

    public static Macd macd(double[] close, int fast, int slow, int signalPeriod) {
        double[] f = ema(close, fast);
        double[] s = ema(close, slow);
        double[] m = nanArray(close.length);
        for (int i = 0; i < close.length; i++) {
            if (!Double.isNaN(f[i]) && !Double.isNaN(s[i])) {
                m[i] = f[i] - s[i];
            }
        }
        double[] sig = ema(m, signalPeriod);
        double[] h = nanArray(close.length);
        for (int i = 0; i < close.length; i++) {
            if (!Double.isNaN(sig[i])) {
                h[i] = m[i] - sig[i];
            }
        }
        return new Macd(m, sig, h);
    }

    public static double[] trueRange(double[] high, double[] low, double[] close) {
        double[] tr = new double[high.length];
        for (int i = 0; i < high.length; i++) {
            double hl = high[i] - low[i];
            if (i == 0) {
                tr[i] = hl;
            } else {
                tr[i] = Math.max(hl, Math.max(Math.abs(high[i] - close[i - 1]), Math.abs(low[i] - close[i - 1])));
            }
        }
        return tr;
    }

    /** Wilder ATR, first value is the simple mean of the first {@code n} true ranges. */
    public static double[] atr(double[] high, double[] low, double[] close, int n) {
        double[] tr = trueRange(high, low, close);
        double[] r = nanArray(tr.length);
        if (tr.length < n) {
            return r;
        }
        double sum = 0;
        for (int i = 0; i < n; i++) {
            sum += tr[i];
        }
        r[n - 1] = sum / n;
        for (int i = n; i < tr.length; i++) {
            r[i] = (r[i - 1] * (n - 1) + tr[i]) / n;
        }
        return r;
    }

    /** Last bar volume divided by the average volume of the {@code n} bars before it. */
    public static double relativeVolume(double[] volume, int n) {
        if (volume.length < n + 1) {
            return Double.NaN;
        }
        double sum = 0;
        for (int i = volume.length - 1 - n; i < volume.length - 1; i++) {
            sum += volume[i];
        }
        return sum == 0 ? Double.NaN : volume[volume.length - 1] / (sum / n);
    }

    /** Rolling VWAP over the last {@code n} bars using typical price (H+L+C)/3. Not an intraday session VWAP. */
    public static double rollingVwap(double[] high, double[] low, double[] close, double[] volume, int n) {
        if (close.length < n) {
            return Double.NaN;
        }
        double pv = 0;
        double vol = 0;
        for (int i = close.length - n; i < close.length; i++) {
            pv += (high[i] + low[i] + close[i]) / 3.0 * volume[i];
            vol += volume[i];
        }
        return vol == 0 ? Double.NaN : pv / vol;
    }

    public static double percentChange(double[] close, int lookback) {
        if (close.length <= lookback) {
            return Double.NaN;
        }
        double base = close[close.length - 1 - lookback];
        return (close[close.length - 1] / base - 1.0) * 100.0;
    }

    /** Highest value over {@code n} bars ending {@code offset} bars before the last bar. */
    public static double highest(double[] v, int n, int offset) {
        int end = v.length - 1 - offset;
        int start = end - n + 1;
        if (start < 0) {
            return Double.NaN;
        }
        double m = Double.NEGATIVE_INFINITY;
        for (int i = start; i <= end; i++) {
            m = Math.max(m, v[i]);
        }
        return m;
    }

    public static double lowest(double[] v, int n, int offset) {
        int end = v.length - 1 - offset;
        int start = end - n + 1;
        if (start < 0) {
            return Double.NaN;
        }
        double m = Double.POSITIVE_INFINITY;
        for (int i = start; i <= end; i++) {
            m = Math.min(m, v[i]);
        }
        return m;
    }

    /** Annualized standard deviation of log returns over the last {@code n} returns, in percent. */
    public static double realizedVolatilityPct(double[] close, int n, int barsPerYear) {
        if (close.length < n + 1) {
            return Double.NaN;
        }
        double[] rets = new double[n];
        for (int i = 0; i < n; i++) {
            int idx = close.length - n + i;
            rets[i] = Math.log(close[idx] / close[idx - 1]);
        }
        double mean = Arrays.stream(rets).average().orElse(0);
        double var = Arrays.stream(rets).map(x -> (x - mean) * (x - mean)).sum() / (n - 1);
        return Math.sqrt(var) * Math.sqrt(barsPerYear) * 100.0;
    }

    public static double lastOf(double[] v) {
        return v.length == 0 ? Double.NaN : v[v.length - 1];
    }

    public static double valueAgo(double[] v, int ago) {
        int i = v.length - 1 - ago;
        return i < 0 ? Double.NaN : v[i];
    }
}
