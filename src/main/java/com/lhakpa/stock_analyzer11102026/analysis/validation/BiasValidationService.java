package com.lhakpa.stock_analyzer11102026.analysis.validation;

import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBias;
import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBiasService;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer;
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
import java.util.TreeMap;

import static java.lang.String.format;

/**
 * Historical validation of the directional-bias engine. For every stored symbol, the score is
 * reconstructed at sampled past dates using ONLY bars dated <= that date (the same slice the live
 * pipeline would have seen), then forward returns over 5/21/63 sessions are measured and grouped
 * into score buckets. A chronological 70/30 split separates development from out-of-sample
 * evidence. Verdict is deliberately conservative — historical observation, not proof of prediction.
 */
public class BiasValidationService {

    private static final int[] HORIZONS = {5, 21, 63};
    private static final int MAX_HORIZON = 63;
    private static final int MIN_HISTORY = 200;   // need SMA200/momentum context for a meaningful score
    private static final int STEP = 5;            // sample every 5th bar — bounds cost and overlap
    private static final int[][] BUCKETS = {{0, 20}, {21, 40}, {41, 60}, {61, 80}, {81, 100}};
    private static final double OOS_SPLIT = 0.7;  // first 70% of each symbol's samples = development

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

    public record BiasReport(int symbolsScanned, int observations, int oosObservations,
                             LocalDate from, LocalDate to, LocalDate oosBoundary,
                             List<BucketStats> buckets, String benchmark,
                             String verdict, List<String> limitations) {
    }

    // ── study ─────────────────────────────────────────────────────────────────

    public BiasReport validate(List<String> symbols, LocalDate from, LocalDate to,
                               RegimeHistory regimes, String benchmarkSymbol) {
        // bucket -> split(dev|oos) -> horizon accs
        Map<Integer, Map<String, Map<String, ForwardStats.Acc>>> acc = new LinkedHashMap<>();
        for (int b = 0; b < BUCKETS.length; b++) {
            acc.put(b, new LinkedHashMap<>(Map.of("dev", accs(), "oos", accs())));
        }

        NavigableMap<LocalDate, Double> bench = benchmarkSeries(benchmarkSymbol);
        int scanned = 0, obs = 0, oosObs = 0;
        LocalDate oosBoundary = null;

        for (String sym : symbols) {
            List<PriceBar> bars = store.load(sym, from, to);
            if (bars.size() < MIN_HISTORY + MAX_HORIZON + 1) {
                continue;
            }
            scanned++;
            int firstIdx = MIN_HISTORY;
            int lastIdx = bars.size() - MAX_HORIZON - 1;
            int samples = Math.max(0, (lastIdx - firstIdx) / STEP + 1);
            int oosStart = firstIdx + (int) (samples * OOS_SPLIT) * STEP;

            for (int t = firstIdx; t <= lastIdx; t += STEP) {
                LocalDate date = bars.get(t).date();
                List<PriceBar> slice = bars.subList(0, t + 1);
                TechnicalSnapshot tech = technicalAnalyzer.analyze(
                        new PriceSeries(sym, Timeframe.DAILY, slice,
                                new DataSourceInfo("stored", null, null, false, null)));
                MarketRegime regime = regimes != null ? regimes.at(date) : MarketRegime.UNKNOWN;
                Clock clock = Clock.fixed(date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant(),
                        ZoneOffset.UTC);
                DirectionalBias bias = biasService.score(slice, tech, regime, clock);

                int bucket = bucketOf(bias.score());
                String split = t < oosStart ? "dev" : "oos";
                if ("oos".equals(split)) {
                    oosObs++;
                    if (oosBoundary == null || date.isBefore(oosBoundary)) {
                        oosBoundary = date;
                    }
                }
                obs++;

                double entry = bars.get(t).close();
                for (int h : HORIZONS) {
                    if (t + h >= bars.size()) {
                        continue;
                    }
                    double fwd = pct(bars.get(t + h).close() / entry - 1);
                    double mae = downsideMae(bars, t, h, entry);
                    Double benchFwd = benchForward(bench, date, h);
                    acc.get(bucket).get(split).get(String.valueOf(h)).add(fwd, mae, benchFwd);
                }
            }
        }

        List<BucketStats> buckets = new ArrayList<>();
        for (int b = 0; b < BUCKETS.length; b++) {
            Map<String, Map<String, ForwardStats.Acc>> splits = acc.get(b);
            int n = splits.get("dev").values().iterator().next().size()
                    + splits.get("oos").values().iterator().next().size();
            buckets.add(new BucketStats(BUCKETS[b][0] + "-" + BUCKETS[b][1], n,
                    build(splits.get("dev")), build(splits.get("oos"))));
        }

        String verdict = verdict(buckets, obs, oosObs);
        List<String> limitations = new ArrayList<>(List.of(
                format("Coverage: %d stored symbols scanned, %d score reconstructions (every %dth bar); " +
                        "survivorship limited to stored universe", scanned, obs, STEP),
                "Scores reconstructed point-in-time — slices end at each sample date, fixed clock makes the last bar complete",
                "Forward windows require " + MAX_HORIZON + " stored bars after the sample — most recent dates excluded",
                "Adjacent samples have overlapping forward windows — observations are correlated, effective independence is lower than n",
                "Dev/OOS split is chronological 70/30 within each symbol — no cross-validation or walk-forward yet",
                "OHLCV as ingested; benchmark forward returns use " + (benchmarkSymbol == null ? "none" : benchmarkSymbol) + " same-session offsets",
                "A bucket pattern that does not hold out-of-sample should be treated as noise"));
        return new BiasReport(scanned, obs, oosObs, from, to, oosBoundary, buckets,
                benchmarkSymbol, verdict, limitations);
    }

    // ── verdict ───────────────────────────────────────────────────────────────

    private String verdict(List<BucketStats> buckets, int obs, int oosObs) {
        if (obs < 150 || oosObs < 40) {
            return "INSUFFICIENT SAMPLE — too few observations to assess predictive value";
        }
        // OOS mean 21-session return + excess by bucket
        double[] oosMean = new double[buckets.size()];
        double[] oosExcess = new double[buckets.size()];
        int[] oosN = new int[buckets.size()];
        boolean anyData = false;
        for (int b = 0; b < buckets.size(); b++) {
            ForwardStats s = buckets.get(b).oos().get("21");
            oosN[b] = s == null ? 0 : s.n();
            oosMean[b] = s == null || s.meanPct() == null ? Double.NaN : s.meanPct();
            oosExcess[b] = s == null || s.excessPct() == null ? Double.NaN : s.excessPct();
            if (oosN[b] >= 20) {
                anyData = true;
            }
        }
        if (!anyData) {
            return "INSUFFICIENT SAMPLE — no score bucket has >=20 out-of-sample observations at the 21-session horizon";
        }
        // top vs bottom populated bucket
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
        boolean ordered = oosMean[hi] > oosMean[lo];
        boolean excess = !Double.isNaN(oosExcess[hi]) && oosExcess[hi] > 0;
        if (ordered && excess) {
            return "LIMITED EVIDENCE — higher scores showed better out-of-sample 21-session outcomes " +
                    "than lower scores and beat the benchmark in the top bucket; historical, not a guarantee";
        }
        if (ordered) {
            return "WEAK EVIDENCE — higher scores ranked above lower out-of-sample but did not beat the benchmark";
        }
        return "NO DEMONSTRATED VALUE — higher scores did not correspond to better out-of-sample outcomes";
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private NavigableMap<LocalDate, Double> benchmarkSeries(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            return new TreeMap<>();
        }
        List<PriceBar> bars = store.load(symbol, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        NavigableMap<LocalDate, Double> m = new TreeMap<>();
        bars.forEach(b -> m.put(b.date(), b.close()));
        return m;
    }

    /** Benchmark forward return over h benchmark trading sessions starting at/after the event date. */
    private static Double benchForward(NavigableMap<LocalDate, Double> bench, LocalDate date, int h) {
        if (bench.isEmpty()) {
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
