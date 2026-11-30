package com.lhakpa.stock_analyzer11102026.analysis.validation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Statistical helpers for historical validation. All methods are deterministic (seeded) and
 * documented — no ML, no external stats library.
 *
 * <p>Key integrity note: forward-return observations from nearby events or symbols measured on
 * the same dates are <b>not</b> independent. CIs therefore use a cluster bootstrap that resamples
 * whole clusters (symbols) rather than individual events, which preserves within-cluster
 * dependence and yields honest (usually wider) intervals.</p>
 */
public final class StatMethods {

    /** Evidence classification for one tested relationship (pattern/factor/strategy vs baseline). */
    public enum Evidence {
        /** OOS window shows positive excess with CI above zero after multiplicity control. */
        PROMISING_OUT_OF_SAMPLE,
        /** Same criteria met, but only on in-sample data (no or too-small OOS segment) — unvalidated. */
        PROMISING_IN_SAMPLE_ONLY,
        /** Direction unclear — CI straddles zero or dev/OOS disagree. */
        INCONCLUSIVE,
        /** Adequate sample but no excess vs baseline within CI. */
        NO_DEMONSTRATED_EDGE,
        /** Adequate sample and underperformed its baseline. */
        UNDERPERFORMED_BASELINE,
        /** Too few observations to evaluate. */
        INSUFFICIENT_SAMPLE
    }

    /** Minimum events required before a claim is evaluated at all. */
    public static final int MIN_SAMPLE = 30;

    private StatMethods() { }

    /**
     * Classify a finding. Rules (documented — applied uniformly, no post-hoc tuning):
     * <ul>
     *   <li>n &lt; {@link #MIN_SAMPLE} → INSUFFICIENT_SAMPLE.</li>
     *   <li>OOS CI entirely above 0 AND excess &gt; 0 AND FDR-adjusted q &lt; 0.10 → PROMISING.</li>
     *   <li>CI entirely below 0 AND excess &lt; 0 → UNDERPERFORMED_BASELINE.</li>
     *   <li>CI straddles 0 with |excess| tiny (&lt; 10bp) → NO_DEMONSTRATED_EDGE.</li>
     *   <li>otherwise → INCONCLUSIVE.</li>
     * </ul>
     */
    public static Evidence classify(int n, Double excessPct, Double ci95LoPct, Double ci95HiPct,
                                    Double qValue) {
        if (n < MIN_SAMPLE) {
            return Evidence.INSUFFICIENT_SAMPLE;
        }
        if (excessPct == null || ci95LoPct == null || ci95HiPct == null) {
            return Evidence.INCONCLUSIVE;
        }
        boolean qOk = qValue == null || qValue < 0.10;
        if (excessPct > 0 && ci95LoPct > 0 && qOk) {
            return Evidence.PROMISING_OUT_OF_SAMPLE;
        }
        if (excessPct < 0 && ci95HiPct < 0) {
            return Evidence.UNDERPERFORMED_BASELINE;
        }
        if (Math.abs(excessPct) < 0.10 && ci95LoPct <= 0 && ci95HiPct >= 0) {
            return Evidence.NO_DEMONSTRATED_EDGE;
        }
        return Evidence.INCONCLUSIVE;
    }

    /**
     * Cluster-bootstrap 95% CI on the mean of {@code values} grouped by {@code clusters}
     * (parallel lists). Resamples whole clusters with replacement — preserves within-cluster
     * dependence. Returns {lo, hi} percentiles of the bootstrap mean distribution; nulls when
     * fewer than 2 clusters or 2 observations exist. Deterministic via fixed seed.
     */
    public static double[] clusterBootstrapCi95(List<Double> values, List<String> clusters, int reps) {
        int n = values == null ? 0 : values.size();
        if (n < 2 || reps <= 0) {
            return new double[]{Double.NaN, Double.NaN}; // reps<=0: no CI requested
        }
        Map<String, List<Double>> byCluster = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            byCluster.computeIfAbsent(clusters == null || clusters.get(i) == null
                    ? "#" + i : clusters.get(i), k -> new ArrayList<>()).add(values.get(i));
        }
        List<List<Double>> pools = new ArrayList<>(byCluster.values());
        if (pools.size() < 2) {
            return new double[]{Double.NaN, Double.NaN};
        }
        Random rng = new Random(0x5EED);
        double[] means = new double[reps];
        for (int r = 0; r < reps; r++) {
            double sum = 0;
            int cnt = 0;
            for (int c = 0; c < pools.size(); c++) {
                List<Double> pick = pools.get(rng.nextInt(pools.size()));
                for (double v : pick) {
                    sum += v;
                    cnt++;
                }
            }
            means[r] = cnt == 0 ? 0 : sum / cnt;
        }
        java.util.Arrays.sort(means);
        return new double[]{means[(int) (0.025 * reps)], means[(int) (0.975 * reps)]};
    }

    /** Mean of the values; NaN on empty. */
    public static double mean(List<Double> v) {
        return v == null || v.isEmpty() ? Double.NaN
                : v.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
    }

    /**
     * Spearman rank correlation between x and y (average ranks for ties, no normality assumption).
     * NaN when n&lt;3 or either side is constant. Used for score-vs-forward-return monotonicity.
     */
    public static double spearman(double[] x, double[] y) {
        int n = x == null || y == null ? 0 : Math.min(x.length, y.length);
        if (n < 3) {
            return Double.NaN;
        }
        double[] rx = ranks(x, n);
        double[] ry = ranks(y, n);
        double mx = 0, my = 0;
        for (int i = 0; i < n; i++) {
            mx += rx[i];
            my += ry[i];
        }
        mx /= n;
        my /= n;
        double cov = 0, vx = 0, vy = 0;
        for (int i = 0; i < n; i++) {
            cov += (rx[i] - mx) * (ry[i] - my);
            vx += (rx[i] - mx) * (rx[i] - mx);
            vy += (ry[i] - my) * (ry[i] - my);
        }
        return vx <= 0 || vy <= 0 ? Double.NaN : cov / Math.sqrt(vx * vy);
    }

    private static double[] ranks(double[] v, int n) {
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) {
            idx[i] = i;
        }
        java.util.Arrays.sort(idx, (a, b) -> Double.compare(v[a], v[b]));
        double[] r = new double[n];
        int i = 0;
        while (i < n) {
            int j = i;
            while (j + 1 < n && v[idx[j + 1]] == v[idx[i]]) {
                j++;
            }
            double avg = (i + j) / 2.0 + 1; // average of ranks i+1..j+1
            for (int k = i; k <= j; k++) {
                r[idx[k]] = avg;
            }
            i = j + 1;
        }
        return r;
    }

    /**
     * Benjamini-Hochberg FDR: returns adjusted q-values in original order.
     * Applied across the family of hypotheses in one report — protects against
     * "looked at 100 cells, found one lucky" false discoveries.
     */
    public static double[] benjaminiHochberg(double[] pvals) {
        int m = pvals.length;
        Integer[] order = new Integer[m];
        for (int i = 0; i < m; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(order, (a, b) -> Double.compare(pvals[a], pvals[b]));
        double[] q = new double[m];
        double prev = 1.0;
        for (int rank = m; rank >= 1; rank--) {
            int i = order[rank - 1];
            prev = Math.min(prev, pvals[i] * m / rank);
            q[i] = Math.min(1.0, prev);
        }
        return q;
    }

    /**
     * Exact two-sided p-value of a one-sample t statistic with df = n-1 (Student t tails via
     * the regularized incomplete beta function). Exactness matters once tests run on cluster
     * means, where df is the number of symbols and can be small.
     */
    public static double tPValue(double t, int n) {
        if (n < 2 || Double.isNaN(t)) {
            return 1.0;
        }
        if (Double.isInfinite(t)) {
            return 0.0;
        }
        double df = n - 1;
        return Math.min(1.0, regIncBeta(df / (df + t * t), df / 2.0, 0.5));
    }

    /**
     * Cluster-robust two-sided p-value for "mean of values ≠ 0": collapses each cluster
     * (symbol) to its mean and runs a one-sample t-test on those means, so df = clusters-1.
     * Correlated observations within a symbol therefore count as one piece of evidence —
     * consistent with the cluster-bootstrap CIs. Null cluster keys are treated as singletons.
     * Returns 1.0 (uninformative) with fewer than 2 clusters.
     */
    public static double clusterTPValue(List<Double> values, List<String> clusters) {
        int n = values == null ? 0 : values.size();
        Map<String, double[]> sums = new LinkedHashMap<>(); // key -> {sum, count}
        for (int i = 0; i < n; i++) {
            String key = clusters == null || clusters.get(i) == null ? "#" + i : clusters.get(i);
            double[] acc = sums.computeIfAbsent(key, k -> new double[2]);
            acc[0] += values.get(i);
            acc[1]++;
        }
        if (sums.size() < 2) {
            return 1.0;
        }
        List<Double> means = sums.values().stream().map(a -> a[0] / a[1]).toList();
        return tPValue(pairedT(means), means.size());
    }

    /** t statistic for mean of paired differences (e.g., ret - benchmark). */
    public static double pairedT(List<Double> diffs) {
        int n = diffs == null ? 0 : diffs.size();
        if (n < 2) {
            return Double.NaN;
        }
        double mean = mean(diffs);
        double var = 0;
        for (double d : diffs) {
            var += (d - mean) * (d - mean);
        }
        double sd = Math.sqrt(var / (n - 1));
        return sd <= 0 ? Double.NaN : mean / (sd / Math.sqrt(n));
    }

    // ── special functions (Numerical Recipes §6.1, §6.4) ──────────────────────

    /** Regularized incomplete beta I_x(a, b). */
    static double regIncBeta(double x, double a, double b) {
        if (x <= 0) {
            return 0.0;
        }
        if (x >= 1) {
            return 1.0;
        }
        double front = Math.exp(lnGamma(a + b) - lnGamma(a) - lnGamma(b)
                + a * Math.log(x) + b * Math.log(1 - x));
        return x < (a + 1) / (a + b + 2)
                ? front * betaContinuedFraction(x, a, b) / a
                : 1.0 - front * betaContinuedFraction(1 - x, b, a) / b;
    }

    private static double betaContinuedFraction(double x, double a, double b) {
        final int maxIter = 300;
        final double eps = 1e-14;
        final double tiny = 1e-300;
        double qab = a + b, qap = a + 1, qam = a - 1;
        double c = 1.0;
        double d = 1.0 / nonZero(1.0 - qab * x / qap, tiny);
        double h = d;
        for (int m = 1; m <= maxIter; m++) {
            int m2 = 2 * m;
            double aa = m * (b - m) * x / ((qam + m2) * (a + m2));
            d = 1.0 / nonZero(1.0 + aa * d, tiny);
            c = nonZero(1.0 + aa / c, tiny);
            h *= d * c;
            aa = -(a + m) * (qab + m) * x / ((a + m2) * (qap + m2));
            d = 1.0 / nonZero(1.0 + aa * d, tiny);
            c = nonZero(1.0 + aa / c, tiny);
            double del = d * c;
            h *= del;
            if (Math.abs(del - 1.0) < eps) {
                break;
            }
        }
        return h;
    }

    private static double nonZero(double v, double tiny) {
        return Math.abs(v) < tiny ? tiny : v;
    }

    /** ln Γ(x) for x &gt; 0 — Lanczos approximation, |rel err| &lt; 2e-10. */
    private static double lnGamma(double x) {
        final double[] cof = {76.18009172947146, -86.50532032941677, 24.01409824083091,
                -1.231739572450155, 0.1208650973866179e-2, -0.5395239384953e-5};
        double y = x;
        double tmp = x + 5.5;
        tmp -= (x + 0.5) * Math.log(tmp);
        double ser = 1.000000000190015;
        for (double c : cof) {
            ser += c / ++y;
        }
        return -tmp + Math.log(2.5066282746310005 * ser / x);
    }
}
