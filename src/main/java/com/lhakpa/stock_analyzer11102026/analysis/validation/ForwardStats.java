package com.lhakpa.stock_analyzer11102026.analysis.validation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Aggregate statistics over forward-window returns observed after historical events.
 * All values are percentages. {@code meanBenchPct} is the average benchmark return over the
 * same windows when a benchmark was supplied; {@code excessPct} = meanPct - meanBenchPct.
 * {@code ci95LoPct}/{@code ci95HiPct} bound the <b>mean excess</b> via a cluster bootstrap —
 * resampling whole symbols, not individual events, so within-symbol dependence is preserved.
 * Historical observation only — not a prediction.
 */
public record ForwardStats(
        int n,
        int clusters,           // distinct symbols contributing (effective-sample hint)
        Double meanPct,
        Double medianPct,
        Double pctPositive,
        Double meanMaePct,      // average maximum-adverse-excursion vs entry close
        Double worstMaePct,     // worst single MAE in the set
        Double meanBenchPct,    // benchmark mean over identical windows (null if none supplied)
        Double excessPct,       // meanPct - meanBenchPct (null if no benchmark)
        Double ci95LoPct,       // cluster-bootstrap 95% CI lower bound on excessPct
        Double ci95HiPct        // cluster-bootstrap 95% CI upper bound on excessPct
) {

    /** Mutable accumulator; {@link #build()} produces the immutable record. */
    public static final class Acc {
        private final List<Double> rets = new ArrayList<>();
        private final List<Double> maes = new ArrayList<>();
        private final List<Double> bench = new ArrayList<>();      // parallel to rets; NaN = none
        private final List<Double> diffs = new ArrayList<>();      // paired ret - bench
        private final List<String> clusters = new ArrayList<>();   // parallel: symbol per obs
        private boolean sawBench;

        /** Record one observation. */
        public void add(String symbol, double retPct, double maePct, Double benchPct) {
            rets.add(retPct);
            maes.add(maePct);
            clusters.add(symbol);
            if (benchPct != null) {
                bench.add(benchPct);
                diffs.add(retPct - benchPct);
                sawBench = true;
            } else {
                bench.add(Double.NaN);
            }
        }

        /** Back-compat convenience (no symbol clustering). */
        public void add(double retPct, double maePct, Double benchPct) {
            add(null, retPct, maePct, benchPct);
        }

        public int size() { return rets.size(); }

        /** Distinct non-null contributing symbols — cheap, avoids a build(0) bootstrap call. */
        public int clusterCount() {
            Set<String> uniq = new LinkedHashSet<>(clusters);
            uniq.remove(null);
            return uniq.size();
        }

        /** Raw paired excess observations (ret - bench), for t-stats. */
        public List<Double> pairedDiffs() { return List.copyOf(diffs); }

        /** Cluster (symbol) key for each paired diff, aligned with {@link #pairedDiffs()}. */
        public List<String> pairedDiffClusters() {
            return java.util.Collections.unmodifiableList(clusterKeysForDiffs());
        }

        public ForwardStats build() { return build(500); }

        public ForwardStats build(int bootstrapReps) {
            if (rets.isEmpty()) {
                return new ForwardStats(0, 0, null, null, null, null, null, null, null, null, null);
            }
            List<Double> sorted = rets.stream().sorted().toList();
            double median = sorted.size() % 2 == 1
                    ? sorted.get(sorted.size() / 2)
                    : (sorted.get(sorted.size() / 2 - 1) + sorted.get(sorted.size() / 2)) / 2;
            double mean = StatMethods.mean(rets);
            long pos = rets.stream().filter(v -> v > 0).count();
            double meanMae = StatMethods.mean(maes);
            double worstMae = maes.stream().mapToDouble(Double::doubleValue).min().orElse(0);
            Set<String> uniq = new LinkedHashSet<>(clusters);
            uniq.remove(null);
            Double meanBench = sawBench
                    ? bench.stream().mapToDouble(Double::doubleValue).filter(v -> !Double.isNaN(v))
                            .average().orElse(0) : null;
            double[] ci = sawBench && !diffs.isEmpty()
                    ? StatMethods.clusterBootstrapCi95(diffs, clusterKeysForDiffs(), bootstrapReps)
                    : new double[]{Double.NaN, Double.NaN};
            return new ForwardStats(rets.size(), uniq.size(), r2(mean), r2(median),
                    r2(pos * 100.0 / rets.size()), r2(meanMae), r2(worstMae),
                    meanBench == null ? null : r2(meanBench),
                    meanBench == null ? null : r2(mean - meanBench),
                    Double.isNaN(ci[0]) ? null : r2(ci[0]),
                    Double.isNaN(ci[1]) ? null : r2(ci[1]));
        }

        /** Clusters aligned with the paired-diff subset (only obs that had a benchmark). */
        private List<String> clusterKeysForDiffs() {
            List<String> out = new ArrayList<>(diffs.size());
            for (int i = 0, d = 0; i < rets.size(); i++) {
                if (!Double.isNaN(bench.get(i)) && d < diffs.size()) {
                    out.add(clusters.get(i));
                    d++;
                }
            }
            return out;
        }

        private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }
    }
}
