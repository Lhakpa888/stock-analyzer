package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBias;
import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBiasService;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Random;
import java.util.TreeMap;

import static java.lang.String.format;

/**
 * Historical validation of the directional-bias engine, split into scan/aggregate phases so
 * validation jobs can persist per-symbol samples and resume without re-scoring:
 *
 * <ol>
 *   <li><b>Scan</b> — {@link #scoreSymbol} reconstructs the score at sampled past dates using
 *       only bars dated ≤ that date, decides the dev/OOS split (which requires the symbol's
 *       full chronological sample count), and emits {@link ValidationSample}s.</li>
 *   <li><b>Aggregate</b> — {@link Aggregator#accept}/{@link Aggregator#build} produces the
 *       {@link BiasReport}: score buckets × forward returns, factor-ablation calibration
 *       (Spearman dev vs OOS), and a conservative verdict.</li>
 * </ol>
 *
 * <p>Ablation sub-scores are normalized factor sums reconstructed from each sample's factor
 * breakdown — research-only; production weights are never touched.</p>
 */
public class BiasValidationService {

    static final int[] HORIZONS = {5, 21, 63};
    public static final List<String> HORIZON_LABELS = List.of("5", "21", "63");
    private static final int MAX_HORIZON = 63;
    private static final int MIN_HISTORY = 200;
    private static final int STEP = 5;
    private static final int[][] BUCKETS = {{0, 20}, {21, 40}, {41, 60}, {61, 80}, {81, 100}};
    private static final int SPEARMAN_RESERVOIR = 50_000;
    private static final int BOOTSTRAP_REPS = 500;
    private static final String FULL_MODEL = "full_six_factor";
    private static final String PAIR_PREFIX = "strongest_pair:";

    private final PriceBarStore store;
    private final TechnicalAnalyzer technicalAnalyzer;
    private final DirectionalBiasService biasService;

    public BiasValidationService(PriceBarStore store, TechnicalAnalyzer technicalAnalyzer,
                                 DirectionalBiasService biasService) {
        this.store = store;
        this.technicalAnalyzer = technicalAnalyzer;
        this.biasService = biasService;
    }

    // ── report model ──────────────────────────────────────────────────────────

    public record BucketStats(String range, int observations,
                              Map<String, ForwardStats> dev, Map<String, ForwardStats> oos) {
    }

    public record AblationRow(String model, int horizon,
                              int devN, Double rhoDev, int oosN, Double rhoOos) {
    }

    public record BiasReport(int symbolsScanned, int observations, int oosObservations,
                             LocalDate from, LocalDate to, LocalDate oosBoundary,
                             List<BucketStats> buckets, String benchmark,
                             List<AblationRow> calibration,
                             UniverseResolver.Coverage coverage,
                             Map<String, String> failedSymbols,
                             String verdict, List<String> limitations) {
    }

    // ── phase 1: per-symbol scan ──────────────────────────────────────────────

    public record ScoreOutcome(List<ValidationSample> samples, int bars) { }

    /**
     * Reconstruct scores for one symbol at every {@value #STEP}th eligible bar. A sample is
     * OOS when dated on/after {@code oosFrom} — one calendar cutoff shared by every symbol
     * (null = no OOS segment). Dev samples whose h-session forward window ends on/after the
     * cutoff have that horizon purged (null) so dev outcomes never use OOS-period prices.
     * Pure per-symbol work — safe on worker threads.
     */
    public ScoreOutcome scoreSymbol(String sym, LocalDate from, LocalDate to,
                                    RegimeHistory regimes, NavigableMap<LocalDate, Double> bench,
                                    LocalDate oosFrom) {
        List<PriceBar> bars = store.load(sym, from, to);
        if (bars.size() < MIN_HISTORY + MAX_HORIZON + 1) {
            return new ScoreOutcome(List.of(), bars.size());
        }
        int firstIdx = MIN_HISTORY;
        int lastIdx = bars.size() - MAX_HORIZON - 1;

        List<ValidationSample> out = new ArrayList<>();
        int seq = 0;
        for (int t = firstIdx; t <= lastIdx; t += STEP, seq++) {
            LocalDate date = bars.get(t).date();
            List<PriceBar> slice = bars.subList(0, t + 1);
            TechnicalSnapshot tech = technicalAnalyzer.analyze(
                    new PriceSeries(sym, Timeframe.DAILY, slice,
                            new DataSourceInfo("stored", null, null, false, null)));
            MarketRegime regime = regimes != null ? regimes.at(date) : MarketRegime.UNKNOWN;
            Clock clock = Clock.fixed(date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant(),
                    ZoneOffset.UTC);
            DirectionalBias bias = biasService.score(slice, tech, regime, clock);

            Map<String, int[]> factors = new LinkedHashMap<>();
            for (DirectionalBias.Factor f : bias.factors()) {
                factors.put(f.name(), new int[]{f.points(), f.maxPoints()});
            }
            double entry = bars.get(t).close();
            final int idx = t;
            boolean oos = oosFrom != null && !date.isBefore(oosFrom);
            // window usable: complete, and (for dev samples) ends strictly before the cutoff
            java.util.function.IntPredicate ok = h -> idx + h < bars.size()
                    && (oos || oosFrom == null || bars.get(idx + h).date().isBefore(oosFrom));
            out.add(new ValidationSample(sym, date, seq, bias.score(), oos, factors,
                    horizons(h -> ok.test(h) ? pct(bars.get(idx + h).close() / entry - 1) : null),
                    horizons(h -> ok.test(h) ? downsideMae(bars, idx, h, entry) : null),
                    horizons(h -> ok.test(h) ? benchForward(bench, date, h) : null)));
        }
        return new ScoreOutcome(out, bars.size());
    }

    private interface HVal { Double at(int h); }
    private static Double[] horizons(HVal f) {
        Double[] out = new Double[HORIZONS.length];
        for (int k = 0; k < HORIZONS.length; k++) {
            out[k] = f.at(HORIZONS[k]);
        }
        return out;
    }

    /** date→close index map for benchmark alignment. */
    public NavigableMap<LocalDate, Double> benchmarkSeries(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            return new TreeMap<>();
        }
        List<PriceBar> bars = store.load(symbol, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        NavigableMap<LocalDate, Double> m = new TreeMap<>();
        bars.forEach(b -> m.put(b.date(), b.close()));
        return m;
    }

    // ── phase 2: aggregation (streaming) ──────────────────────────────────────

    /** Streaming aggregator over {@link ValidationSample}s. */
    public static class Aggregator {
        private final Map<Integer, Map<String, Map<String, ForwardStats.Acc>>> acc = new LinkedHashMap<>();
        private final Map<String, PairAcc> devPairs = new LinkedHashMap<>();
        private final Map<String, PairAcc> oosPairs = new LinkedHashMap<>();
        private int obs, oosObs;
        private LocalDate oosBoundary;

        public Aggregator() {
            for (int b = 0; b < BUCKETS.length; b++) {
                acc.put(b, new LinkedHashMap<>(Map.of("dev", accs(), "oos", accs())));
            }
        }

        public void accept(ValidationSample s) {
            int bucket = bucketOf(s.score());
            String split = s.oos() ? "oos" : "dev";
            if (s.oos()) {
                oosObs++;
                if (oosBoundary == null || s.date().isBefore(oosBoundary)) {
                    oosBoundary = s.date();
                }
            }
            obs++;
            Map<String, Double> modelScores = new LinkedHashMap<>();
            modelScores.put(FULL_MODEL, (double) s.score());
            for (Map.Entry<String, int[]> f : s.factors().entrySet()) {
                if (f.getValue()[1] > 0) {
                    modelScores.put(f.getKey(), f.getValue()[0] * 100.0 / f.getValue()[1]);
                }
            }
            for (int k = 0; k < HORIZONS.length; k++) {
                String hk = HORIZON_LABELS.get(k);
                Double fwd = s.fwd()[k];
                if (fwd == null) {
                    continue;
                }
                acc.get(bucket).get(split).get(hk)
                        .add(s.symbol(), fwd, s.mae()[k] == null ? 0 : s.mae()[k], s.bench()[k]);
                Map<String, PairAcc> sink = s.oos() ? oosPairs : devPairs;
                for (Map.Entry<String, Double> ms : modelScores.entrySet()) {
                    sink.computeIfAbsent(ms.getKey() + "|" + HORIZONS[k],
                                    kk -> new PairAcc(SPEARMAN_RESERVOIR))
                            .add(ms.getValue(), fwd);
                }
            }
        }

        public int observations() { return obs; }
        public int oosObservations() { return oosObs; }
        public LocalDate oosBoundary() { return oosBoundary; }

        public BiasReport build(int scanned, LocalDate from, LocalDate to, String benchmark,
                                UniverseResolver.Coverage coverage, Map<String, String> failed) {
            String pairName = strongestPair(devPairs);
            for (int h : HORIZONS) {
                combine(devPairs, oosPairs, pairName, h);
            }

            List<BucketStats> buckets = new ArrayList<>();
            for (int b = 0; b < BUCKETS.length; b++) {
                Map<String, Map<String, ForwardStats.Acc>> splits = acc.get(b);
                int n = splits.get("dev").values().iterator().next().size()
                        + splits.get("oos").values().iterator().next().size();
                buckets.add(new BucketStats(BUCKETS[b][0] + "-" + BUCKETS[b][1], n,
                        BiasValidationService.build(splits.get("dev")),
                        BiasValidationService.build(splits.get("oos"))));
            }

            List<AblationRow> calibration = new ArrayList<>();
            allModels(devPairs, oosPairs).forEach(model -> {
                for (int h : HORIZONS) {
                    PairAcc dev = devPairs.get(model + "|" + h);
                    PairAcc oos = oosPairs.get(model + "|" + h);
                    calibration.add(new AblationRow(model, h,
                            dev == null ? 0 : dev.size(), dev == null ? null : r3(dev.spearman()),
                            oos == null ? 0 : oos.size(), oos == null ? null : r3(oos.spearman())));
                }
            });
            calibration.sort((a, b2) -> {
                int c = Integer.compare(a.horizon(), b2.horizon());
                return c != 0 ? c : a.model().compareTo(b2.model());
            });

            String verdict = verdict(buckets, obs, oosObs, calibration);
            List<String> limitations = new ArrayList<>(List.of(
                    format("Coverage: %d stored symbols scanned, %d score reconstructions (every %dth bar); "
                            + "%d symbols failed and are listed in failedSymbols",
                            scanned, obs, STEP, failed.size()),
                    "Current-constituent analysis — delisted symbols absent (survivorship limitation)",
                    "Scores reconstructed point-in-time — slices end at each sample date, fixed clock makes the last bar complete",
                    "Adjacent samples overlap forward windows — cluster bootstrap CIs (by symbol) quantify uncertainty; n overstates independence",
                    "Dev/OOS split is one calendar cutoff for all symbols" + (oosBoundary == null ? " (no OOS samples)"
                            : " (first OOS sample " + oosBoundary + ")") + "; dev horizons whose window reaches the cutoff are purged; "
                            + "'strongest_pair' selected on development data only",
                    "Ablation sub-scores are normalized factor sums — research reconstructions, NOT candidate production weights",
                    "Spearman rho measures monotone score-vs-return association; rho near zero = no demonstrated value",
                    "OHLCV split/dividend-adjusted; benchmark forwards use " + (benchmark == null ? "none" : benchmark) + " same-session offsets",
                    "A bucket pattern that does not hold out-of-sample should be treated as noise"));
            return new BiasReport(scanned, obs, oosObs, from, to, oosBoundary, buckets,
                    benchmark, calibration, coverage, failed, verdict, limitations);
        }

        // ── ablation internals ────────────────────────────────────────────────

        /**
         * Single factors = whatever names the scorer actually emitted (read from the dev
         * reservoirs), so ablation can never drift out of sync with DirectionalBiasService.
         */
        private static List<String> singleFactors(Map<String, PairAcc> devPairs) {
            List<String> out = new ArrayList<>();
            for (String k : devPairs.keySet()) {
                String model = k.substring(0, k.lastIndexOf('|'));
                if (!model.equals(FULL_MODEL) && !model.startsWith(PAIR_PREFIX) && !out.contains(model)) {
                    out.add(model);
                }
            }
            return out;
        }

        private static String strongestPair(Map<String, PairAcc> devPairs) {
            String best1 = null, best2 = null;
            double r1 = -1, r2 = -1;
            for (String f : singleFactors(devPairs)) {
                PairAcc pa = devPairs.get(f + "|21");
                double rho = pa == null ? 0 : Math.abs(pa.spearman());
                if (rho > r1) {
                    r2 = r1;
                    best2 = best1;
                    r1 = rho;
                    best1 = f;
                } else if (rho > r2) {
                    r2 = rho;
                    best2 = f;
                }
            }
            return best1 == null ? null : PAIR_PREFIX + best1 + "+" + (best2 == null ? "" : best2);
        }

        private static void combine(Map<String, PairAcc> devPairs, Map<String, PairAcc> oosPairs,
                                    String pairName, int h) {
            if (pairName == null || !pairName.startsWith(PAIR_PREFIX)) {
                return;
            }
            String[] parts = pairName.substring(PAIR_PREFIX.length()).split("\\+");
            if (parts.length < 2 || parts[1].isEmpty()) {
                return;
            }
            mergePair(devPairs, pairName, parts[0], parts[1], h);
            mergePair(oosPairs, pairName, parts[0], parts[1], h);
        }

        /**
         * Merge two single-factor reservoirs into a composite. Same-seeded reservoirs over
         * identical add-streams evict identically, so index i aligns across factor reservoirs —
         * {@code a.yAt(i)} and {@code b.xAt(i)} are the same underlying sample.
         */
        private static void mergePair(Map<String, PairAcc> pairs, String name, String f1, String f2, int h) {
            PairAcc a = pairs.get(f1 + "|" + h);
            PairAcc b = pairs.get(f2 + "|" + h);
            if (a == null || b == null) {
                return;
            }
            PairAcc out = new PairAcc(SPEARMAN_RESERVOIR);
            int n = Math.min(a.size(), b.size());
            for (int i = 0; i < n; i++) {
                out.addRaw((a.xAt(i) + b.xAt(i)) / 2.0, a.yAt(i));
            }
            pairs.put(name + "|" + h, out);
        }

        private static List<String> allModels(Map<String, PairAcc> dev, Map<String, PairAcc> oos) {
            List<String> out = new ArrayList<>();
            dev.keySet().forEach(k -> {
                String m = k.substring(0, k.lastIndexOf('|'));
                if (!out.contains(m)) {
                    out.add(m);
                }
            });
            oos.keySet().forEach(k -> {
                String m = k.substring(0, k.lastIndexOf('|'));
                if (!out.contains(m)) {
                    out.add(m);
                }
            });
            return out;
        }

        private static String verdict(List<BucketStats> buckets, int obs, int oosObs,
                                      List<AblationRow> calibration) {
            if (obs < 150 || oosObs < 40) {
                return "INSUFFICIENT SAMPLE — too few observations to assess predictive value";
            }
            double[] oosMean = new double[buckets.size()];
            double[] oosExcess = new double[buckets.size()];
            double[] oosExcessLo = new double[buckets.size()];
            int[] oosN = new int[buckets.size()];
            boolean anyData = false;
            for (int b = 0; b < buckets.size(); b++) {
                ForwardStats s = buckets.get(b).oos().get("21");
                oosN[b] = s == null ? 0 : s.n();
                oosMean[b] = s == null || s.meanPct() == null ? Double.NaN : s.meanPct();
                oosExcess[b] = s == null || s.excessPct() == null ? Double.NaN : s.excessPct();
                oosExcessLo[b] = s == null || s.ci95LoPct() == null ? Double.NaN : s.ci95LoPct();
                if (oosN[b] >= 20) {
                    anyData = true;
                }
            }
            if (!anyData) {
                return "INSUFFICIENT SAMPLE — no score bucket has >=20 out-of-sample observations at the 21-session horizon";
            }
            int lo = -1, hi = -1;
            for (int b = 0; b < buckets.size(); b++) {
                if (oosN[b] >= 20) {
                    if (lo == -1) {
                        lo = b;
                    }
                    hi = b;
                }
            }
            if (lo == hi || Double.isNaN(oosMean[lo]) || Double.isNaN(oosMean[hi])) {
                return "INSUFFICIENT SPREAD — observations do not span enough distinct score buckets out-of-sample";
            }
            Double rho = calibration.stream()
                    .filter(r -> r.model().equals(FULL_MODEL) && r.horizon() == 21)
                    .map(AblationRow::rhoOos).findFirst().orElse(null);
            boolean ordered = oosMean[hi] > oosMean[lo];
            // top-bucket excess must be positive AND its symbol-cluster 95% CI must clear zero
            boolean excess = !Double.isNaN(oosExcess[hi]) && oosExcess[hi] > 0
                    && !Double.isNaN(oosExcessLo[hi]) && oosExcessLo[hi] > 0;
            boolean monotone = rho != null && !Double.isNaN(rho) && rho > 0.05;
            if (ordered && excess && monotone) {
                return "LIMITED EVIDENCE — higher scores showed better out-of-sample 21-session outcomes, "
                        + "beat the benchmark in the top bucket (95% CI above zero), and score was monotonically associated "
                        + "with returns (OOS rho=" + format("%.2f", rho) + "); historical, not a guarantee";
            }
            if (ordered || monotone) {
                return "WEAK EVIDENCE — partial out-of-sample signal (bucket order or rank correlation), "
                        + "but not all criteria met; treat as unvalidated";
            }
            return "NO DEMONSTRATED VALUE — higher scores did not correspond to better out-of-sample outcomes";
        }
    }

    // ── legacy sync composition ───────────────────────────────────────────────

    public BiasReport validate(List<String> symbols, LocalDate from, LocalDate to,
                               RegimeHistory regimes, String benchmarkSymbol) {
        return validate(symbols, from, to, regimes, benchmarkSymbol, null);
    }

    public BiasReport validate(List<String> symbols, LocalDate from, LocalDate to,
                               RegimeHistory regimes, String benchmarkSymbol,
                               UniverseResolver.Coverage coverage) {
        return validate(symbols, from, to, regimes, benchmarkSymbol, coverage,
                DevOosSplit.defaultCutoff(from, to, coverage != null ? coverage : storedSpan(symbols)));
    }

    /** @param oosFrom shared calendar dev/OOS cutoff (null = development only) */
    public BiasReport validate(List<String> symbols, LocalDate from, LocalDate to,
                               RegimeHistory regimes, String benchmarkSymbol,
                               UniverseResolver.Coverage coverage, LocalDate oosFrom) {
        NavigableMap<LocalDate, Double> bench = benchmarkSeries(benchmarkSymbol);
        Aggregator agg = new Aggregator();
        int scanned = 0;
        Map<String, String> failed = new LinkedHashMap<>();
        for (String sym : symbols) {
            try {
                ScoreOutcome s = scoreSymbol(sym, from, to, regimes, bench, oosFrom);
                if (s.bars() >= MIN_HISTORY + MAX_HORIZON + 1) {
                    scanned++;
                    s.samples().forEach(agg::accept);
                }
            } catch (RuntimeException e) {
                failed.put(sym, e.getMessage());
            }
        }
        return agg.build(scanned, from, to, benchmarkSymbol, coverage, failed);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    /** Stored data span of the given symbols — used to place a default cutoff without coverage. */
    private UniverseResolver.Coverage storedSpan(List<String> symbols) {
        var stats = store.symbolStats();
        LocalDate first = null, last = null;
        for (String sym : symbols) {
            var st = stats.get(sym);
            if (st == null || st.first() == null || st.last() == null) {
                continue;
            }
            first = first == null || st.first().isBefore(first) ? st.first() : first;
            last = last == null || st.last().isAfter(last) ? st.last() : last;
        }
        return new UniverseResolver.Coverage(symbols.size(), 0, 0, 0, List.of(), first, last);
    }

    private static Double benchForward(NavigableMap<LocalDate, Double> bench, LocalDate date, int h) {
        if (bench == null || bench.isEmpty()) {
            return null;
        }
        Map.Entry<LocalDate, Double> start = bench.ceilingEntry(date);
        if (start == null) {
            return null;
        }
        Map.Entry<LocalDate, Double> end = start;
        for (int k = 0; k < h; k++) {
            end = bench.higherEntry(end.getKey());
            if (end == null) {
                return null;
            }
        }
        return pct(end.getValue() / start.getValue() - 1);
    }

    private static int bucketOf(int score) {
        for (int b = 0; b < BUCKETS.length; b++) {
            if (score >= BUCKETS[b][0] && score <= BUCKETS[b][1]) {
                return b;
            }
        }
        return BUCKETS.length - 1;
    }

    private static double downsideMae(List<PriceBar> bars, int i, int h, double entry) {
        double mn = entry;
        for (int j = i + 1; j <= Math.min(i + h, bars.size() - 1); j++) {
            mn = Math.min(mn, bars.get(j).low());
        }
        return pct(mn / entry - 1);
    }

    private static double pct(double v) { return v * 100.0; }

    private static double r3(double v) { return Double.isNaN(v) ? Double.NaN
            : Math.round(v * 1000.0) / 1000.0; }

    private static Map<String, ForwardStats.Acc> accs() {
        Map<String, ForwardStats.Acc> m = new TreeMap<>();
        for (int h : HORIZONS) {
            m.put(String.valueOf(h), new ForwardStats.Acc());
        }
        return m;
    }

    private static Map<String, ForwardStats> build(Map<String, ForwardStats.Acc> accs) {
        Map<String, ForwardStats> out = new TreeMap<>();
        accs.forEach((k, a) -> out.put(k, a.build(BOOTSTRAP_REPS)));
        return out;
    }

    /**
     * Reservoir of paired (score, forward-return) observations for Spearman. All instances share
     * a seed and receive identical add-streams, so reservoirs stay index-aligned across models —
     * which is what makes composite-model merging sound.
     */
    static final class PairAcc {
        private final int cap;
        private final List<Double> xs = new ArrayList<>();
        private final List<Double> ys = new ArrayList<>();
        private final Random rng = new Random(7);
        private long seen;

        PairAcc(int cap) { this.cap = cap; }

        void add(double x, double y) {
            seen++;
            if (seen <= cap) {
                xs.add(x);
                ys.add(y);
            } else {
                int idx = rng.nextInt((int) seen);
                if (idx < cap) {
                    xs.set(idx, x);
                    ys.set(idx, y);
                }
            }
        }

        void addRaw(double x, double y) {
            xs.add(x);
            ys.add(y);
        }

        int size() { return xs.size(); }
        double xAt(int i) { return xs.get(i); }
        double yAt(int i) { return ys.get(i); }

        double spearman() {
            return StatMethods.spearman(xs.stream().mapToDouble(Double::doubleValue).toArray(),
                    ys.stream().mapToDouble(Double::doubleValue).toArray());
        }
    }
}
