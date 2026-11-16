package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.lhakpa.stock_analyzer11102026.analysis.candle.CandleMetrics;
import com.lhakpa.stock_analyzer11102026.analysis.candle.CandlePatterns;
import com.lhakpa.stock_analyzer11102026.analysis.candle.MarketStructure;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static java.lang.String.format;

/**
 * Historical validation of the candlestick signals the app already detects. Every stored symbol's
 * bars are screened with the same {@link CandlePatterns} detectors using only bars up to each index
 * — identical to what the live pipeline would have seen at that close. Forward outcomes are
 * measured from the signal bar's close over 5/10/21 sessions, with direction-aware maximum adverse
 * excursion and a same-universe baseline of non-event bars.
 * <p>Integrity controls: completed forward windows only, same-pattern events suppressed inside a
 * horizon window (overlapping-event control), context features computed point-in-time.</p>
 */
public class PatternStudyService {

    private static final int[] HORIZONS = {5, 10, 21};
    private static final int MAX_HORIZON = 21;
    private static final int WARMUP = 60;          // detection + SMA/level context needs history
    private static final double NEAR_LEVEL_PCT = 0.03;
    private static final double RVOL_THRESHOLD = 1.3;

    private final PriceBarStore store;

    public PatternStudyService(PriceBarStore store) {
        this.store = store;
    }

    // ── report model ──────────────────────────────────────────────────────────

    public record Split(String dimension, String bucket, Map<String, ForwardStats> windows) {
    }

    public record PatternResult(String pattern, String direction, int events,
                                Map<String, ForwardStats> windows, List<Split> splits) {
    }

    public record StudyReport(int symbolsScanned, int symbolsWithEvents, int totalEvents,
                              LocalDate from, LocalDate to,
                              Map<String, ForwardStats> baselineWindows,
                              List<PatternResult> patterns,
                              List<String> limitations) {
    }

    // ── study ─────────────────────────────────────────────────────────────────

    public StudyReport study(List<String> symbols, LocalDate from, LocalDate to,
                             RegimeHistory regimeHistory) {
        Map<String, ForwardStats.Acc> baseAcc = accs();
        // patternName -> horizon accumulators (direction is already part of the name, e.g.
        // BULLISH_ENGULFING vs BEARISH_ENGULFING are separate studies)
        Map<String, Map<String, ForwardStats.Acc>> pat = new LinkedHashMap<>();
        Map<String, String> dirByPattern = new LinkedHashMap<>();
        Map<String, Integer> eventCounts = new LinkedHashMap<>();
        // patternName -> "dimension|bucket" -> horizon accumulators
        Map<String, Map<String, Map<String, ForwardStats.Acc>>> splitAcc = new LinkedHashMap<>();

        int scanned = 0, withEvents = 0, total = 0;

        for (String sym : symbols) {
            List<PriceBar> bars = store.load(sym, from, to);
            if (bars.size() < WARMUP + MAX_HORIZON + 1) {
                continue;
            }
            scanned++;
            double[] closes = bars.stream().mapToDouble(PriceBar::close).toArray();
            double[] sma200 = sma(closes, 200);

            // last counted index per pattern within this symbol — overlap suppression
            Map<String, Integer> lastCounted = new HashMap<>();
            boolean hadEvent = false;

            for (int i = WARMUP; i + MAX_HORIZON < bars.size(); i++) {
                List<CandlePatterns.PatternMatch> matches = CandlePatterns.at(bars, i);
                if (matches.isEmpty()) {
                    // non-event bar feeds the baseline
                    double entry = closes[i];
                    for (int h : HORIZONS) {
                        baseAcc.get(String.valueOf(h))
                                .add(pct(closes[i + h] / entry - 1), downsideMae(bars, i, h, entry), null);
                    }
                    continue;
                }
                Ctx ctx = null; // computed lazily on first counted event at this bar
                for (CandlePatterns.PatternMatch m : matches) {
                    String key = m.name();
                    Integer last = lastCounted.get(key);
                    if (last != null && i - last < MAX_HORIZON) {
                        continue; // overlapping event — suppress
                    }
                    lastCounted.put(key, i);
                    if (ctx == null) {
                        ctx = context(bars, i, closes, sma200, regimeHistory);
                    }
                    hadEvent = true;
                    total++;
                    eventCounts.merge(key, 1, Integer::sum);
                    dirByPattern.putIfAbsent(key, m.direction().name());

                    double entry = closes[i];
                    for (int h : HORIZONS) {
                        double fwd = pct(closes[i + h] / entry - 1);
                        double mae = mae(bars, i, h, entry, m.direction());
                        pat.computeIfAbsent(key, k -> accs()).get(String.valueOf(h)).add(fwd, mae, null);
                        for (String[] split : ctx.splits) {
                            splitAcc.computeIfAbsent(key, k -> new LinkedHashMap<>())
                                    .computeIfAbsent(split[0] + "|" + split[1], d -> accs())
                                    .get(String.valueOf(h)).add(fwd, mae, null);
                        }
                    }
                }
            }
            if (hadEvent) {
                withEvents++;
            }
        }

        List<PatternResult> results = new ArrayList<>();
        pat.forEach((name, w) -> {
            List<Split> splits = new ArrayList<>();
            splitAcc.getOrDefault(name, Map.of()).forEach((sk, acc) -> {
                int pipe = sk.indexOf('|');
                splits.add(new Split(sk.substring(0, pipe), sk.substring(pipe + 1), build(acc)));
            });
            results.add(new PatternResult(name, dirByPattern.getOrDefault(name, "NEUTRAL"),
                    eventCounts.getOrDefault(name, 0), build(w), splits));
        });
        results.sort((a, b) -> Integer.compare(b.events(), a.events()));

        List<String> limitations = new ArrayList<>(List.of(
                format("Coverage: %d stored symbols scanned (%d produced events), %d counted events; " +
                        "only symbols with stored bars — delisted names absent (survivorship)",
                        scanned, withEvents, total),
                "Events within " + MAX_HORIZON + " bars of the same pattern suppressed (overlap control)",
                "Forward windows ending after the last stored bar are excluded (incomplete windows)",
                "OHLCV as ingested — splits/dividends only adjusted if the provider adjusted them",
                "Direction-aware MAE: downside excursion for bullish/neutral, upside for bearish",
                "Baseline = non-event bars across the same eligible windows — not a tradable strategy",
                "Historical observation only; a >50% win rate alone does not establish predictive value"));
        return new StudyReport(scanned, withEvents, total, from, to,
                build(baseAcc), results, limitations);
    }

    // ── context splits (all computed from bars <= i only) ─────────────────────

    private record Ctx(List<String[]> splits) {
    }

    private Ctx context(List<PriceBar> bars, int i, double[] closes, double[] sma200,
                        RegimeHistory regimes) {
        List<String[]> s = new ArrayList<>();
        double close = closes[i];

        if (i < sma200.length && !Double.isNaN(sma200[i])) {
            s.add(new String[]{"vs_sma200", close >= sma200[i] ? "above" : "below"});
        }
        if (regimes != null) {
            MarketRegime r = regimes.at(bars.get(i).date());
            s.add(new String[]{"market_regime",
                    r == MarketRegime.FAVORABLE ? "favorable"
                            : r == MarketRegime.UNFAVORABLE ? "unfavorable" : "other"});
        }
        double avgVol = CandleMetrics.avgVolume(bars, i, CandlePatterns.BASELINE);
        if (avgVol > 0) {
            s.add(new String[]{"rel_volume", bars.get(i).volume() / avgVol >= RVOL_THRESHOLD ? "high" : "low"});
        }
        List<PriceBar> hist = bars.subList(0, i + 1);
        List<MarketStructure.Level> levels = MarketStructure.levels(hist, 3, 0.015, 12);
        String sr = "none";
        double bestD = NEAR_LEVEL_PCT;
        for (MarketStructure.Level l : levels) {
            double d = Math.abs(l.price() - close) / close;
            if (d <= bestD) {
                bestD = d;
                sr = l.isResistance() ? "near_resistance" : "near_support";
            }
        }
        s.add(new String[]{"near_level", sr});
        MarketStructure.Trend t = MarketStructure.structure(hist, 3).trend();
        s.add(new String[]{"structure", t == MarketStructure.Trend.UPTREND ? "uptrend"
                : t == MarketStructure.Trend.DOWNTREND ? "downtrend" : "consolidating"});
        return new Ctx(s);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static double pct(double v) { return v * 100.0; }

    /** Direction-aware max adverse excursion over bars (i, i+h]. */
    private static double mae(List<PriceBar> bars, int i, int h, double entry,
                            CandlePatterns.PatternMatch.Direction dir) {
        if (dir == CandlePatterns.PatternMatch.Direction.BEARISH) {
            double mx = entry;
            for (int j = i + 1; j <= i + h; j++) {
                mx = Math.max(mx, bars.get(j).high());
            }
            return pct(mx / entry - 1); // adverse for a bearish read = rally
        }
        return downsideMae(bars, i, h, entry);
    }

    private static double downsideMae(List<PriceBar> bars, int i, int h, double entry) {
        double mn = entry;
        for (int j = i + 1; j <= i + h; j++) {
            mn = Math.min(mn, bars.get(j).low());
        }
        return pct(mn / entry - 1);
    }

    private static double[] sma(double[] v, int n) {
        double[] out = new double[v.length];
        double sum = 0;
        for (int i = 0; i < v.length; i++) {
            sum += v[i];
            if (i >= n) {
                sum -= v[i - n];
            }
            out[i] = i >= n - 1 ? sum / n : Double.NaN;
        }
        return out;
    }

    private static Map<String, ForwardStats.Acc> accs() {
        Map<String, ForwardStats.Acc> m = new TreeMap<>();
        for (int h : HORIZONS) {
            m.put(String.valueOf(h), new ForwardStats.Acc());
        }
        return m;
    }

    private static Map<String, ForwardStats> build(Map<String, ForwardStats.Acc> accs) {
        Map<String, ForwardStats> out = new TreeMap<>();
        accs.forEach((k, a) -> out.put(k, a.build()));
        return out;
    }
}
