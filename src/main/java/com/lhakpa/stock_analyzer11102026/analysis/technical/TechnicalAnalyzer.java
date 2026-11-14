package com.lhakpa.stock_analyzer11102026.analysis.technical;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;

import java.util.ArrayList;
import java.util.List;

import static com.lhakpa.stock_analyzer11102026.analysis.technical.Indicators.highest;
import static com.lhakpa.stock_analyzer11102026.analysis.technical.Indicators.lastOf;
import static com.lhakpa.stock_analyzer11102026.analysis.technical.Indicators.lowest;
import static com.lhakpa.stock_analyzer11102026.analysis.technical.Indicators.valueAgo;

/** Computes a {@link TechnicalSnapshot} from a price series. Stateless and deterministic. */
public class TechnicalAnalyzer {

    static final double MIN_MOVE_PCT = 0.2;
    private static final int SLOPE_LOOKBACK = 20;

    private final ScoringProperties props;

    public TechnicalAnalyzer(ScoringProperties props) {
        this.props = props;
    }

    public static int requiredBars(Timeframe tf) {
        return tf.maLong() + (tf == Timeframe.DAILY ? SLOPE_LOOKBACK : 4);
    }

    public TechnicalSnapshot analyze(PriceSeries series) {
        Timeframe tf = series.timeframe();
        List<String> warnings = new ArrayList<>();
        int n = series.size();
        if (n == 0) {
            warnings.add("No price bars available");
            return emptySnapshot(series, warnings);
        }
        double[] c = series.closes();
        double[] h = series.highs();
        double[] l = series.lows();
        double[] v = series.volumes();

        int required = requiredBars(tf);
        int slopeLookback = tf == Timeframe.DAILY ? SLOPE_LOOKBACK : 4;
        if (n < required) {
            warnings.add("Only " + n + " bars available; long-term trend analysis requires at least " + required + " bars");
        }

        double[] smaLongArr = Indicators.sma(c, tf.maLong());
        Double smaLong = num(lastOf(smaLongArr));
        Double smaLongPrior = num(valueAgo(smaLongArr, slopeLookback));
        Boolean smaLongRising = smaLong != null && smaLongPrior != null ? smaLong > smaLongPrior : null;
        if (smaLongRising == null) {
            smaLong = null;
        }

        Indicators.Macd macd = Indicators.macd(c, 12, 26, 9);
        double[] atrArr = Indicators.atr(h, l, c, 14);
        Double close = c[n - 1];
        Double atr = num(lastOf(atrArr));

        int volWindow = tf.maMid();
        Double rvol = num(Indicators.relativeVolume(v, volWindow));
        Double avgVol = n >= volWindow ? num(lastOf(Indicators.sma(v, volWindow))) : null;
        Double avgDollarVol = avgVol == null ? null : avgVol * num(lastOf(Indicators.sma(c, volWindow)));

        int yearBars = tf.barsPerYear();
        Double high52 = n >= yearBars ? num(highest(h, yearBars, 0)) : null;
        Double low52 = n >= yearBars ? num(lowest(l, yearBars, 0)) : null;
        if (high52 == null) {
            warnings.add("Less than one year of bars; 52-week high/low unavailable");
        }
        Boolean newHigh = n > yearBars ? h[n - 1] >= highest(h, yearBars - 1, 1) : null;

        int pivotWindow = tf.maShort();
        Double pivot = num(highest(h, pivotWindow, 1));
        Double support = num(lowest(l, Math.max(3, tf.maShort() / 2), 0));

        int adWindow = tf == Timeframe.DAILY ? 25 : 5;
        int q = tf.barsPerQuarter();
        Double perf3 = num(Indicators.percentChange(c, q));
        Double perf6 = num(Indicators.percentChange(c, 2 * q));
        Double perf12 = num(Indicators.percentChange(c, 4 * q));

        Double smaShort = num(lastOf(Indicators.sma(c, tf.maShort())));
        Double smaMid = num(lastOf(Indicators.sma(c, tf.maMid())));

        TechnicalSnapshot partial = new TechnicalSnapshot(
                series.symbol(), tf, n, series.last().date(), close,
                smaShort, smaMid, smaLong, smaLongRising,
                num(lastOf(Indicators.ema(c, 21))),
                num(lastOf(Indicators.rsi(c, 14))),
                num(lastOf(macd.macd())), num(lastOf(macd.signal())), num(lastOf(macd.histogram())),
                atr, atr == null ? null : atr / close * 100.0,
                rvol, avgVol, avgDollarVol,
                num(Indicators.rollingVwap(h, l, c, v, Math.min(20, n))),
                high52, low52,
                high52 == null ? null : (1 - close / high52) * 100.0,
                low52 == null ? null : (close / low52 - 1) * 100.0,
                newHigh, pivot, support, null,
                upDownVolumeRatio(c, v, volWindow),
                countDays(c, v, adWindow, true), countDays(c, v, adWindow, false),
                perf3, perf6, perf12, weightedPerformance(c, q),
                warnings);
        return withPattern(partial, detectPattern(partial));
    }

    private SetupPattern detectPattern(TechnicalSnapshot s) {
        if (!s.hasLongTermData() || s.atr14() == null || s.pivot() == null || s.smaShort() == null
                || s.smaMid() == null || s.relativeVolume() == null) {
            return SetupPattern.INSUFFICIENT_DATA;
        }
        double close = s.lastClose();
        if (close > s.pivot()) {
            return s.relativeVolume() >= props.getBreakoutRvol()
                    ? SetupPattern.BREAKOUT_CONFIRMED : SetupPattern.BREAKOUT_UNCONFIRMED;
        }
        boolean uptrend = close > s.smaMid() && s.smaMid() > s.smaLong();
        if (!uptrend) {
            return SetupPattern.NONE;
        }
        boolean nearMa = Math.abs(close - s.smaShort()) <= s.atr14() || Math.abs(close - s.smaMid()) <= s.atr14();
        if (nearMa && close <= s.pivot() * 0.97) {
            return SetupPattern.PULLBACK_TO_SUPPORT;
        }
        if (close >= s.pivot() * 0.95) {
            return SetupPattern.NEAR_PIVOT;
        }
        return SetupPattern.NONE;
    }

    /** Counts accumulation (up) or distribution (down) bars: move of at least 0.2% on volume above the prior bar. */
    static Integer countDays(double[] c, double[] v, int window, boolean up) {
        if (c.length < window + 1) {
            return null;
        }
        int count = 0;
        for (int i = c.length - window; i < c.length; i++) {
            double ch = (c[i] / c[i - 1] - 1) * 100.0;
            boolean higherVolume = v[i] > v[i - 1];
            if (higherVolume && (up ? ch >= MIN_MOVE_PCT : ch <= -MIN_MOVE_PCT)) {
                count++;
            }
        }
        return count;
    }

    private static Double upDownVolumeRatio(double[] c, double[] v, int window) {
        if (c.length < window + 1) {
            return null;
        }
        double upVol = 0;
        double downVol = 0;
        for (int i = c.length - window; i < c.length; i++) {
            if (c[i] > c[i - 1]) {
                upVol += v[i];
            } else if (c[i] < c[i - 1]) {
                downVol += v[i];
            }
        }
        if (downVol == 0) {
            return upVol == 0 ? null : 99.0;
        }
        return upVol / downVol;
    }

    /**
     * Relative-strength proxy: 0.4*ROC(3m) + 0.2*ROC(6m) + 0.2*ROC(9m) + 0.2*ROC(12m), cumulative returns in percent.
     * This is NOT the proprietary IBD Relative Strength Rating.
     */
    private static Double weightedPerformance(double[] c, int q) {
        if (c.length < 4 * q + 1) {
            return null;
        }
        double[] weights = {0.4, 0.2, 0.2, 0.2};
        double total = 0;
        for (int k = 0; k < 4; k++) {
            total += weights[k] * Indicators.percentChange(c, (k + 1) * q);
        }
        return total;
    }

    private static Double num(double d) {
        return Double.isFinite(d) ? d : null;
    }

    private static TechnicalSnapshot withPattern(TechnicalSnapshot s, SetupPattern p) {
        return new TechnicalSnapshot(s.symbol(), s.timeframe(), s.barCount(), s.lastDate(), s.lastClose(), s.smaShort(),
                s.smaMid(), s.smaLong(), s.smaLongRising(), s.ema21(), s.rsi14(), s.macd(), s.macdSignal(),
                s.macdHistogram(), s.atr14(), s.atrPct(), s.relativeVolume(), s.avgVolume50(), s.avgDollarVolume50(),
                s.rollingVwap20(), s.high52w(), s.low52w(), s.pctBelowHigh52w(), s.pctAboveLow52w(), s.newHigh52w(),
                s.pivot(), s.support(), p, s.upDownVolumeRatio50(), s.accumulationDays25(), s.distributionDays25(),
                s.perf3mPct(), s.perf6mPct(), s.perf12mPct(), s.weightedPerformancePct(), s.warnings());
    }

    private static TechnicalSnapshot emptySnapshot(PriceSeries s, List<String> warnings) {
        return new TechnicalSnapshot(s.symbol(), s.timeframe(), 0, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                SetupPattern.INSUFFICIENT_DATA, null, null, null, null, null, null, null, warnings);
    }
}
