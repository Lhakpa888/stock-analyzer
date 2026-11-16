package com.lhakpa.stock_analyzer11102026.analysis.validation;

import java.util.ArrayList;
import java.util.List;

/**
 * Aggregate statistics over forward-window returns observed after historical events.
 * All values are percentages. {@code meanBenchPct} is the average benchmark return over the
 * same windows when a benchmark was supplied; {@code excessPct} = meanPct - meanBenchPct.
 * Historical observation only — not a prediction.
 */
public record ForwardStats(
        int n,
        Double meanPct,
        Double medianPct,
        Double pctPositive,
        Double meanMaePct,     // average maximum-adverse-excursion vs entry close (negative = drawdown seen)
        Double worstMaePct,    // worst single MAE in the set
        Double meanBenchPct,   // benchmark mean over identical windows (null if none supplied)
        Double excessPct       // meanPct - meanBenchPct (null if no benchmark)
) {

    /** Mutable accumulator; {@link #build()} produces the immutable record. */
    public static final class Acc {
        private final List<Double> rets = new ArrayList<>();
        private final List<Double> maes = new ArrayList<>();
        private final List<Double> bench = new ArrayList<>();
        private boolean sawBench;

        public void add(double retPct, double maePct, Double benchPct) {
            rets.add(retPct);
            maes.add(maePct);
            if (benchPct != null) {
                bench.add(benchPct);
                sawBench = true;
            }
        }

        public int size() { return rets.size(); }

        public ForwardStats build() {
            if (rets.isEmpty()) {
                return new ForwardStats(0, null, null, null, null, null, null, null);
            }
            List<Double> sorted = rets.stream().sorted().toList();
            double median = sorted.size() % 2 == 1
                    ? sorted.get(sorted.size() / 2)
                    : (sorted.get(sorted.size() / 2 - 1) + sorted.get(sorted.size() / 2)) / 2;
            double mean = rets.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            long pos = rets.stream().filter(v -> v > 0).count();
            double meanMae = maes.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double worstMae = maes.stream().mapToDouble(Double::doubleValue).min().orElse(0);
            Double meanBench = sawBench
                    ? bench.stream().mapToDouble(Double::doubleValue).average().orElse(0) : null;
            return new ForwardStats(rets.size(), r2(mean), r2(median), r2(pos * 100.0 / rets.size()),
                    r2(meanMae), r2(worstMae), meanBench == null ? null : r2(meanBench),
                    meanBench == null ? null : r2(mean - meanBench));
        }

        private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }
    }
}
