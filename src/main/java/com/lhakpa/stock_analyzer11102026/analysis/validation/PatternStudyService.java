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
import java.util.NavigableMap;
import java.util.Random;
import java.util.TreeMap;

import static java.lang.String.format;

/**
 * Historical validation of the candlestick signals the app already detects, split into two
 * phases so large-universe runs can persist per-symbol work:
 *
 * <ol>
 *   <li><b>Scan</b> — {@link #scanSymbol} screens one symbol's bars with
 *       {@link CandlePatterns#at} point-in-time and emits {@link ValidationEvent}s: counted
 *       pattern events plus strided non-event baseline observations.</li>
 *   <li><b>Aggregate</b> — {@link Aggregator#accept} consumes events (streamed from memory
 *       or JDBC) and {@link Aggregator#build} produces the {@link StudyReport}: 5/10/21/63-day
 *       windows, time-aligned benchmark excess, direction-normalized bearish stats, context
 *       splits, matched baselines, dev/OOS split, cluster-bootstrap CIs, and Benjamini-Hochberg
 *       evidence labels.</li>
 * </ol>
 *
 * <p>Integrity controls: completed forward windows only; same-pattern events suppressed within
 * {@value #SUPPRESS} bars; context computed point-in-time; baseline obs reservoir-capped.</p>
 */
public class PatternStudyService {

    static final int[] HORIZONS = {5, 10, 21, 63};
    public static final List<String> HORIZON_LABELS = List.of("5", "10", "21", "63");
    private static final int MAX_HORIZON = 63;
    private static final int SUPPRESS = 21;
    private static final int WARMUP = 60;
    private static final int PRIMARY_HORIZON = 21;
    private static final double NEAR_LEVEL_PCT = 0.03;
    private static final int BREAKOUT_LOOKBACK = 10;
    private static final double PULLBACK_OFF_HIGH = 0.02;
    private static final int BASELINE_RESERVOIR = 20_000;
    private static final int BASELINE_STRIDE = 5;      // every 5th non-event bar feeds baselines
    private static final int BOOTSTRAP_REPS = 500;

    private final PriceBarStore store;

    public PatternStudyService(PriceBarStore store) {
        this.store = store;
    }

    // ── report model ──────────────────────────────────────────────────────────

    public record Split(String dimension, String bucket, Map<String, ForwardStats> windows) { }

    public record PatternResult(
            String pattern, String direction,
            int events, int clusters,
            Map<String, ForwardStats> windows,
            Map<String, ForwardStats> dnWindows,
            Map<String, ForwardStats> dev,
            Map<String, ForwardStats> oos,
            List<Split> splits,
            String evidence, Double qValue) { }

    public record StudyReport(
            int symbolsScanned, int symbolsWithEvents, int totalEvents,
            UniverseResolver.Coverage coverage,
            LocalDate from, LocalDate to, LocalDate devCutoff,
            Map<String, ForwardStats> baselineWindows,
            Map<String, Map<String, ForwardStats>> matchedBaseline,
            List<PatternResult> patterns,
            Map<String, String> failedSymbols,
            List<String> limitations) { }

    // ── phase 1: per-symbol scan ──────────────────────────────────────────────

    public record ScanOutcome(List<ValidationEvent> events, int bars, boolean hadEvent) { }

    /**
     * Scan one symbol's stored bars and emit events. Pure per-symbol work — safe to run on
     * worker threads (no shared state). Baseline obs are sampled every
     * {@value #BASELINE_STRIDE}th non-event bar.
     */
    public ScanOutcome scanSymbol(String sym, LocalDate from, LocalDate to,
                                  RegimeHistory regimeHistory, List<PriceBar> benchBars,
                                  int baselineStride) {
        List<PriceBar> bars = store.load(sym, from, to);
        if (bars.size() < WARMUP + MAX_HORIZON + 1) {
            return new ScanOutcome(List.of(), bars.size(), false);
        }
        Bench b = benchBars == null || benchBars.isEmpty() ? null : new Bench(benchBars);
        double[] closes = bars.stream().mapToDouble(PriceBar::close).toArray();
        double[] sma200 = sma(closes, 200);
        Map<String, Integer> lastCounted = new HashMap<>();
        List<ValidationEvent> out = new ArrayList<>();
        int stride = Math.max(1, baselineStride);
        int nonEventSeen = 0;
        boolean hadEvent = false;

        for (int i = WARMUP; i + MAX_HORIZON < bars.size(); i++) {
            final int idx = i;
            List<CandlePatterns.PatternMatch> matches = CandlePatterns.at(bars, i);
            if (matches.isEmpty()) {
                if (++nonEventSeen % stride != 0) {
                    continue;
                }
                final double entry = closes[i];
                out.add(new ValidationEvent(sym, bars.get(i).date(), ValidationEvent.BASELINE,
                        "NEUTRAL", cheapCtx(bars, i, closes, sma200, regimeHistory), Map.of(),
                        horizons(h -> pct(closes[idx + h] / entry - 1)),
                        horizons(h -> downsideMae(bars, idx, h, entry)),
                        horizons(h -> b == null ? null : b.forward(bars.get(idx).date(), h))));
                continue;
            }
            Ctx ctx = null;
            for (CandlePatterns.PatternMatch m : matches) {
                Integer last = lastCounted.get(m.name());
                if (last != null && i - last < SUPPRESS) {
                    continue;
                }
                lastCounted.put(m.name(), i);
                if (ctx == null) {
                    ctx = context(bars, i, closes, sma200, regimeHistory);
                }
                hadEvent = true;
                final double entry = closes[i];
                Map<String, String> ctxMap = new LinkedHashMap<>();
                ctx.splits.forEach(s -> ctxMap.put(s[0], s[1]));
                out.add(new ValidationEvent(sym, bars.get(i).date(), m.name(), m.direction().name(),
                        ctx.matchKey, ctxMap,
                        horizons(h -> pct(closes[idx + h] / entry - 1)),
                        horizons(h -> mae(bars, idx, h, entry, m.direction())),
                        horizons(h -> b == null ? null : b.forward(bars.get(idx).date(), h))));
            }
        }
        return new ScanOutcome(out, bars.size(), hadEvent);
    }

    private interface HVal { Double at(int h); }
    private static Double[] horizons(HVal f) {
        Double[] out = new Double[HORIZONS.length];
        for (int k = 0; k < HORIZONS.length; k++) {
            out[k] = f.at(HORIZONS[k]);
        }
        return out;
    }

    // ── phase 2: aggregation (streaming) ──────────────────────────────────────

    /** Streaming aggregator — feed events via {@link #accept}, then {@link #build}. */
    public static class Aggregator {
        private final LocalDate devCutoff;
        private final Map<String, ReservoirAcc> baseAcc = resAccs();
        private final Map<String, Map<String, ReservoirAcc>> matched = new LinkedHashMap<>();
        private final Map<String, Map<String, ForwardStats.Acc>> pat = new LinkedHashMap<>();
        private final Map<String, Map<String, ForwardStats.Acc>> patDn = new LinkedHashMap<>();
        private final Map<String, Map<String, ForwardStats.Acc>> patDnOos = new LinkedHashMap<>();
        private final Map<String, Map<String, ForwardStats.Acc>> patDev = new LinkedHashMap<>();
        private final Map<String, Map<String, ForwardStats.Acc>> patOos = new LinkedHashMap<>();
        private final Map<String, Map<String, Map<String, ForwardStats.Acc>>> splitAcc = new LinkedHashMap<>();
        private final Map<String, String> dirByPattern = new LinkedHashMap<>();
        private final Map<String, Integer> eventCounts = new LinkedHashMap<>();
        private int total;

        public Aggregator(LocalDate devCutoff) { this.devCutoff = devCutoff; }

        public void accept(ValidationEvent e) {
            boolean oos = devCutoff != null && !e.date().isBefore(devCutoff);
            if (ValidationEvent.BASELINE.equals(e.pattern())) {
                for (int k = 0; k < HORIZONS.length; k++) {
                    String hk = HORIZON_LABELS.get(k);
                    if (e.fwd()[k] != null) {
                        baseAcc.get(hk).add(e.symbol(), e.fwd()[k],
                                e.mae()[k] == null ? 0 : e.mae()[k], e.bench()[k]);
                        if (!e.matchKey().isBlank()) {
                            matched.computeIfAbsent(e.matchKey(), kk -> resAccs()).get(hk)
                                    .add(e.symbol(), e.fwd()[k], e.mae()[k] == null ? 0 : e.mae()[k],
                                            e.bench()[k]);
                        }
                    }
                }
                return;
            }
            String key = e.pattern();
            total++;
            eventCounts.merge(key, 1, Integer::sum);
            dirByPattern.putIfAbsent(key, e.direction());
            boolean bearish = "BEARISH".equals(e.direction());
            for (int k = 0; k < HORIZONS.length; k++) {
                String hk = HORIZON_LABELS.get(k);
                Double fwd = e.fwd()[k];
                if (fwd == null) {
                    continue;
                }
                double maeV = e.mae()[k] == null ? 0 : e.mae()[k];
                pat.computeIfAbsent(key, kk -> accs()).get(hk).add(e.symbol(), fwd, maeV, e.bench()[k]);
                if (oos) {
                    patOos.computeIfAbsent(key, kk -> accs()).get(hk).add(e.symbol(), fwd, maeV, e.bench()[k]);
                } else if (!DevOosSplit.crossesCutoff(e.date(), HORIZONS[k], devCutoff)) {
                    // dev windows reaching into the OOS period are purged (no look-ahead overlap)
                    patDev.computeIfAbsent(key, kk -> accs()).get(hk).add(e.symbol(), fwd, maeV, e.bench()[k]);
                }
                if (bearish) {
                    Double dnBench = e.bench()[k] == null ? null : -e.bench()[k];
                    patDn.computeIfAbsent(key, kk -> accs()).get(hk).add(e.symbol(), -fwd, maeV, dnBench);
                    if (oos) {
                        patDnOos.computeIfAbsent(key, kk -> accs()).get(hk)
                                .add(e.symbol(), -fwd, maeV, dnBench);
                    }
                }
                for (Map.Entry<String, String> ctxDim : e.ctx().entrySet()) {
                    splitAcc.computeIfAbsent(key, kk -> new LinkedHashMap<>())
                            .computeIfAbsent(ctxDim.getKey() + "|" + ctxDim.getValue(), d -> accs())
                            .get(hk).add(e.symbol(), fwd, maeV, e.bench()[k]);
                }
            }
        }

        public int totalEvents() { return total; }

        private boolean isBearish(String pattern) {
            return "BEARISH".equals(dirByPattern.get(pattern));
        }

        /**
         * Label one pattern at the primary horizon. Prefers OOS stats; when the OOS segment is
         * too small (or absent — no devCutoff), falls back to full-sample stats but never lets
         * that fallback claim {@code PROMISING_OUT_OF_SAMPLE}. Bearish patterns use
         * direction-normalized accumulators so a subsequent fall counts as success.
         */
        private StatMethods.Evidence evidence(String name, Map<String, ForwardStats.Acc> rawAll,
                                              Double q) {
            boolean bear = isBearish(name);
            String primary = String.valueOf(PRIMARY_HORIZON);
            Map<String, ForwardStats.Acc> oosAccs = (bear ? patDnOos : patOos).getOrDefault(name, Map.of());
            Map<String, ForwardStats.Acc> allAccs = bear ? patDn.getOrDefault(name, rawAll) : rawAll;
            ForwardStats.Acc oosAcc = oosAccs.get(primary);
            boolean useOos = oosAcc != null && oosAcc.size() >= StatMethods.MIN_SAMPLE;
            ForwardStats s = (useOos ? oosAcc : allAccs.getOrDefault(primary, new ForwardStats.Acc()))
                    .build(BOOTSTRAP_REPS);
            var label = StatMethods.classify(s.n(), s.excessPct(), s.ci95LoPct(), s.ci95HiPct(), q);
            return !useOos && label == StatMethods.Evidence.PROMISING_OUT_OF_SAMPLE
                    ? StatMethods.Evidence.PROMISING_IN_SAMPLE_ONLY : label;
        }

        public StudyReport build(int scanned, int withEvents, UniverseResolver.Coverage coverage,
                                 LocalDate from, LocalDate to, Map<String, String> failed) {
            Map<String, Double> qByPattern = new LinkedHashMap<>();
            List<String> tested = new ArrayList<>();
            List<Double> pvals = new ArrayList<>();
            String primary = String.valueOf(PRIMARY_HORIZON);
            pat.forEach((name, rawAcc) -> {
                // bearish patterns are tested on direction-normalized outcomes (fall = favorable)
                var acc = isBearish(name) ? patDn.getOrDefault(name, rawAcc) : rawAcc;
                List<Double> diffs = acc.get(primary).pairedDiffs();
                if (diffs.size() >= StatMethods.MIN_SAMPLE) {
                    tested.add(name);
                    // cluster-robust: one observation per symbol, matching the bootstrap CIs
                    pvals.add(StatMethods.clusterTPValue(diffs, acc.get(primary).pairedDiffClusters()));
                }
            });
            double[] q = StatMethods.benjaminiHochberg(
                    pvals.stream().mapToDouble(Double::doubleValue).toArray());
            for (int i = 0; i < tested.size(); i++) {
                qByPattern.put(tested.get(i), q[i]);
            }

            List<PatternResult> results = new ArrayList<>();
            pat.forEach((name, w) -> {
                List<Split> splits = new ArrayList<>();
                splitAcc.getOrDefault(name, Map.of()).forEach((sk, acc) -> {
                    int pipe = sk.indexOf('|');
                    splits.add(new Split(sk.substring(0, pipe), sk.substring(pipe + 1), PatternStudyService.build(acc)));
                });
                Map<String, ForwardStats> oosWindows = PatternStudyService.build(patOos.getOrDefault(name, Map.of()));
                var evLabel = evidence(name, w, qByPattern.get(name));
                results.add(new PatternResult(name, dirByPattern.getOrDefault(name, "NEUTRAL"),
                        eventCounts.getOrDefault(name, 0),
                        w.values().stream().mapToInt(ForwardStats.Acc::clusterCount).max().orElse(0),
                        PatternStudyService.build(w), patDn.containsKey(name) ? PatternStudyService.build(patDn.get(name)) : Map.of(),
                        PatternStudyService.build(patDev.getOrDefault(name, Map.of())), oosWindows, splits,
                        evLabel.name(), qByPattern.get(name)));
            });
            results.sort((a, b2) -> Integer.compare(b2.events(), a.events()));

            Map<String, Map<String, ForwardStats>> matchedOut = new TreeMap<>();
            matched.forEach((cell, acc) -> matchedOut.put(cell, buildRes(acc)));

            List<String> limitations = new ArrayList<>(List.of(
                    format("Coverage: %d stored symbols scanned (%d produced events), %d counted events; "
                            + "%d symbols failed and are listed in failedSymbols",
                            scanned, withEvents, total, failed.size()),
                    "Current-constituent analysis: index membership is as-of today — delisted names are "
                            + "absent (survivorship limitation, not survivorship-bias-free)",
                    "Same-pattern events within " + SUPPRESS + " bars suppressed; residual dependence "
                            + "handled via symbol-cluster bootstrap CIs and cluster-mean t-tests "
                            + "(df = symbols - 1), not claimed independence",
                    "Dev events whose forward window may reach the cutoff are purged per horizon "
                            + "(conservative calendar span: sessions x 7/5 + 5 days)",
                    "63-session windows overlap earlier windows of the same event — horizons are not independent",
                    "Forward windows ending after the last stored bar are excluded (incomplete windows)",
                    "Bars are Alpaca split/dividend-adjusted (adjustment=all at ingestion)",
                    "Direction-aware MAE: downside for bullish/neutral, upside for bearish; "
                            + "direction-normalized windows flip bearish outcomes so positive = favorable",
                    "Matched baseline = non-event bars in the same regime|volume|vsSMA200 cell, "
                            + "sampled every " + BASELINE_STRIDE + "th bar, reservoir-capped at "
                            + BASELINE_RESERVOIR + " obs/cell",
                    "Evidence labels use OOS-preferred stats + Benjamini-Hochberg q<0.10 across the "
                            + "pattern family at the " + PRIMARY_HORIZON + "-bar horizon; bearish patterns "
                            + "are judged on direction-normalized outcomes",
                    devCutoff == null
                            ? "No dev/OOS cutoff — all labels are in-sample; PROMISING_IN_SAMPLE_ONLY is not validated"
                            : "Dev/OOS cutoff " + devCutoff + "; patterns with <" + StatMethods.MIN_SAMPLE
                                    + " OOS events fall back to in-sample stats (labeled IN_SAMPLE_ONLY if promising)",
                    "Historical observation only; a >50% win rate alone does not establish value"));
            return new StudyReport(scanned, withEvents, total, coverage, from, to, devCutoff,
                    PatternStudyService.buildRes(baseAcc), matchedOut, results, failed, limitations);
        }
    }

    // ── legacy sync composition ───────────────────────────────────────────────

    public StudyReport study(List<String> symbols, LocalDate from, LocalDate to,
                             RegimeHistory regimeHistory, List<PriceBar> bench,
                             LocalDate devCutoff, UniverseResolver.Coverage coverage) {
        Aggregator agg = new Aggregator(devCutoff);
        int scanned = 0, withEvents = 0;
        Map<String, String> failed = new LinkedHashMap<>();
        for (String sym : symbols) {
            try {
                ScanOutcome s = scanSymbol(sym, from, to, regimeHistory, bench, BASELINE_STRIDE);
                if (s.bars() >= WARMUP + MAX_HORIZON + 1) {
                    scanned++;
                    if (s.hadEvent()) {
                        withEvents++;
                    }
                    s.events().forEach(agg::accept);
                }
            } catch (RuntimeException e) {
                failed.put(sym, e.getMessage());
            }
        }
        return agg.build(scanned, withEvents, coverage, from, to, failed);
    }

    /** Legacy signature preserved for existing callers/tests. */
    public StudyReport study(List<String> symbols, LocalDate from, LocalDate to,
                             RegimeHistory regimeHistory) {
        return study(symbols, from, to, regimeHistory, null, null, null);
    }

    // ── benchmark ─────────────────────────────────────────────────────────────

    /** Time-aligned benchmark forward return over h benchmark sessions from the first
     *  benchmark bar on/after the event date. */
    private record Bench(NavigableMap<LocalDate, Integer> idxByDate, List<PriceBar> bars) {
        Bench(List<PriceBar> bars) {
            this(new TreeMap<>(), bars);
            for (int k = 0; k < bars.size(); k++) {
                this.idxByDate.put(bars.get(k).date(), k);
            }
        }
        Double forward(LocalDate eventDate, int h) {
            var e = idxByDate.ceilingEntry(eventDate);
            if (e == null) {
                return null;
            }
            int i0 = e.getValue();
            int i1 = i0 + h;
            if (i1 >= bars.size()) {
                return null;
            }
            return pct(bars.get(i1).close() / bars.get(i0).close() - 1);
        }
    }

    // ── context splits (all computed from bars <= i only) ─────────────────────

    private record Ctx(List<String[]> splits, String matchKey) { }

    private String cheapCtx(List<PriceBar> bars, int i, double[] closes, double[] sma200,
                            RegimeHistory regimes) {
        String regime = "unknown";
        if (regimes != null) {
            regime = regimes.at(bars.get(i).date()).name().toLowerCase();
        }
        double avgVol = CandleMetrics.avgVolume(bars, i, CandlePatterns.BASELINE);
        String vol = avgVol <= 0 ? "na" : volBucket(bars.get(i).volume() / avgVol);
        String sma = i < sma200.length && !Double.isNaN(sma200[i])
                ? (closes[i] >= sma200[i] ? "above" : "below") : "na";
        return regime + "|" + vol + "|" + sma;
    }

    private static String volBucket(double relVol) {
        return relVol < 1.0 ? "low" : relVol <= 1.5 ? "mid" : "high";
    }

    private Ctx context(List<PriceBar> bars, int i, double[] closes, double[] sma200,
                        RegimeHistory regimes) {
        List<String[]> s = new ArrayList<>();
        double close = closes[i];
        String match = cheapCtx(bars, i, closes, sma200, regimes);

        if (i < sma200.length && !Double.isNaN(sma200[i])) {
            s.add(new String[]{"vs_sma200", close >= sma200[i] ? "above" : "below"});
        }
        if (regimes != null) {
            s.add(new String[]{"market_regime", regimes.at(bars.get(i).date()).name().toLowerCase()});
        }
        double avgVol = CandleMetrics.avgVolume(bars, i, CandlePatterns.BASELINE);
        if (avgVol > 0) {
            s.add(new String[]{"rel_volume", volBucket(bars.get(i).volume() / avgVol)});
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
        double hi10 = Double.MIN_VALUE;
        boolean broke = false;
        for (int k = Math.max(0, i - BREAKOUT_LOOKBACK + 1); k <= i; k++) {
            hi10 = Math.max(hi10, closes[k]);
            int look = Math.min(k, 50);
            if (look >= 50) {
                double priorHi = Double.MIN_VALUE;
                for (int j = k - look; j < k; j++) {
                    priorHi = Math.max(priorHi, closes[j]);
                }
                if (closes[k] > priorHi) {
                    broke = true;
                }
            }
        }
        s.add(new String[]{"move_state", broke ? "post_breakout"
                : (t == MarketStructure.Trend.UPTREND && close <= hi10 * (1 - PULLBACK_OFF_HIGH))
                        ? "pullback" : "none"});
        return new Ctx(s, match);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static double pct(double v) { return v * 100.0; }

    private static double mae(List<PriceBar> bars, int i, int h, double entry,
                            CandlePatterns.PatternMatch.Direction dir) {
        if (dir == CandlePatterns.PatternMatch.Direction.BEARISH) {
            double mx = entry;
            for (int j = i + 1; j <= i + h; j++) {
                mx = Math.max(mx, bars.get(j).high());
            }
            return pct(mx / entry - 1);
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

    private static Map<String, ReservoirAcc> resAccs() {
        Map<String, ReservoirAcc> m = new TreeMap<>();
        for (int h : HORIZONS) {
            m.put(String.valueOf(h), new ReservoirAcc(BASELINE_RESERVOIR));
        }
        return m;
    }

    private static Map<String, ForwardStats> build(Map<String, ForwardStats.Acc> accs) {
        Map<String, ForwardStats> out = new TreeMap<>();
        accs.forEach((k, a) -> out.put(k, a.build(BOOTSTRAP_REPS)));
        return out;
    }

    private static Map<String, ForwardStats> buildRes(Map<String, ReservoirAcc> accs) {
        Map<String, ForwardStats> out = new TreeMap<>();
        accs.forEach((k, a) -> out.put(k, a.build()));
        return out;
    }

    /** Reservoir-capped baseline accumulator — bounds memory at multi-million-observation scale. */
    static final class ReservoirAcc {
        private final int cap;
        private final List<Double> rets = new ArrayList<>();
        private final List<Double> maes = new ArrayList<>();
        private final List<Double> bench = new ArrayList<>();
        private final List<String> clusters = new ArrayList<>();
        private final Random rng = new Random(42);
        private long seen;

        ReservoirAcc(int cap) { this.cap = cap; }

        void add(String sym, double ret, double mae, Double benchPct) {
            seen++;
            int idx = (int) seen <= cap ? -1 : rng.nextInt((int) seen);
            if (seen <= cap) {
                rets.add(ret);
                maes.add(mae);
                bench.add(benchPct == null ? Double.NaN : benchPct);
                clusters.add(sym);
            } else if (idx < cap) {
                rets.set(idx, ret);
                maes.set(idx, mae);
                bench.set(idx, benchPct == null ? Double.NaN : benchPct);
                clusters.set(idx, sym);
            }
        }

        ForwardStats build() {
            ForwardStats.Acc a = new ForwardStats.Acc();
            for (int i = 0; i < rets.size(); i++) {
                Double bv = Double.isNaN(bench.get(i)) ? null : bench.get(i);
                a.add(clusters.get(i), rets.get(i), maes.get(i), bv);
            }
            return a.build(BOOTSTRAP_REPS);
        }
    }
}
