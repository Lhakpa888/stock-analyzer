package com.lhakpa.stock_analyzer11102026.application.scoreboard;

import com.lhakpa.stock_analyzer11102026.analysis.validation.StatMethods;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * How past Radar picks did against the benchmark, from adjusted stored daily bars.
 * <ul>
 *   <li>Sessions are counted on the benchmark's calendar. Entry is the open of the first session after the scan's
 *       {@code asOf} date (scans run after the close); exit is the close of session {@code h}, counting the entry
 *       day as session 1. The benchmark's return uses the same two dates.</li>
 *   <li>A window that runs past the last benchmark session is PENDING, never zero. A stock with no bar on the
 *       entry or exit date is MISSING and counted, so stocks that stop trading do not silently vanish.</li>
 *   <li>For each horizon, a stock's first appearance counts; later appearances whose entry falls inside that
 *       counted window are REPEATs. Picks and "did not qualify" are de-duplicated separately.</li>
 *   <li>Below {@link StatMethods#MIN_SAMPLE} scored picks the counts are given and the result is
 *       TOO_EARLY_TO_TELL; averages are left out. The 95% range is a bootstrap clustered by scan date.</li>
 * </ul>
 * Results are before trading costs.
 */
public final class PickScoreboard {

    public static final List<Integer> HORIZONS = List.of(5, 20, 60);
    public static final Set<String> PICK_STATES = Set.of("READY_FOR_REVIEW", "APPROACHING_ENTRY", "WATCHLIST");
    public static final Set<String> NOT_QUALIFIED_STATES = Set.of("INVALIDATED", "INSUFFICIENT_DATA");
    public static final String TOO_EARLY = "TOO_EARLY_TO_TELL";
    static final List<String> STATE_ORDER = List.of("READY_FOR_REVIEW", "APPROACHING_ENTRY", "WATCHLIST");
    static final List<String> BAND_ORDER = List.of("80+", "70–79", "60–69", "below 60");
    static final List<String> REGIME_ORDER = List.of("FAVORABLE", "UNCERTAIN", "UNFAVORABLE", "UNKNOWN");
    private static final int BOOTSTRAP_REPS = 2000;

    private PickScoreboard() { }

    /** One saved Radar candidate from a completed LIVE scan. */
    public record Pick(long scanRunId, String ticker, LocalDate asOf, String state, double canSlimScore,
                       String regime, boolean hasReport) { }

    /** SCORED, PENDING, MISSING or REPEAT; prices and returns only when SCORED (percent values). */
    public record Outcome(int horizon, String status, LocalDate entryDate, LocalDate exitDate, Double entryPrice,
                          Double exitPrice, Double returnPct, Double benchmarkReturnPct, Double excessPct) { }

    public record PickResult(long scanRunId, String ticker, LocalDate asOf, String state, double canSlimScore,
                             String regime, boolean qualified, boolean hasReport, List<Outcome> outcomes) { }

    /** Aggregates are null below the minimum sample. */
    public record HorizonStats(int horizon, int scored, int pending, int missing, int repeats,
                               Double avgReturnPct, Double medianReturnPct, Double avgBenchmarkReturnPct,
                               Double avgExcessPct, Double excessCi95LoPct, Double excessCi95HiPct,
                               Double pctBeatBenchmark, String verdict) { }

    public record Group(String name, List<HorizonStats> stats) { }

    public record Report(String benchmark, LocalDate dataThrough, List<Integer> horizons, int minSample,
                         List<HorizonStats> allPicks, List<HorizonStats> didNotQualify, List<Group> byState,
                         List<Group> byCanSlimBand, List<Group> byRegime, List<PickResult> picks,
                         List<String> notes) { }

    public static Report compute(List<Pick> picks, Function<String, List<PriceBar>> barsOf, List<PriceBar> benchmark,
                                 String benchmarkSymbol) {
        Map<LocalDate, PriceBar> bench = new HashMap<>();
        List<LocalDate> calendar = new ArrayList<>();
        for (PriceBar b : benchmark) {
            bench.put(b.date(), b);
            calendar.add(b.date());
        }
        calendar.sort(Comparator.naturalOrder());

        List<Pick> ordered = picks.stream()
                .filter(p -> p.asOf() != null
                        && (PICK_STATES.contains(p.state()) || NOT_QUALIFIED_STATES.contains(p.state())))
                .sorted(Comparator.comparing(Pick::asOf).thenComparing(Pick::scanRunId).thenComparing(Pick::ticker))
                .toList();
        Map<String, Map<LocalDate, PriceBar>> stockBars = new HashMap<>();
        // last counted exit session index per (group, ticker, horizon)
        Map<String, Integer> windowEnd = new HashMap<>();
        List<PickResult> results = new ArrayList<>();
        for (Pick p : ordered) {
            boolean qualified = PICK_STATES.contains(p.state());
            Map<LocalDate, PriceBar> sb = stockBars.computeIfAbsent(p.ticker(), t -> index(barsOf.apply(t)));
            int entryIdx = firstAfter(calendar, p.asOf());
            List<Outcome> outcomes = new ArrayList<>();
            for (int h : HORIZONS) {
                String key = qualified + "|" + p.ticker() + "|" + h;
                Integer end = windowEnd.get(key);
                if (end != null && entryIdx >= 0 && entryIdx <= end || end != null && entryIdx < 0) {
                    outcomes.add(new Outcome(h, "REPEAT", null, null, null, null, null, null, null));
                    continue;
                }
                int exitIdx = entryIdx < 0 ? -1 : entryIdx + h - 1;
                if (entryIdx < 0 || exitIdx >= calendar.size()) {
                    windowEnd.put(key, Integer.MAX_VALUE); // repeats wait until this window can end
                    LocalDate entry = entryIdx < 0 ? null : calendar.get(entryIdx);
                    outcomes.add(new Outcome(h, "PENDING", entry, null, null, null, null, null, null));
                    continue;
                }
                windowEnd.put(key, exitIdx);
                LocalDate entry = calendar.get(entryIdx);
                LocalDate exit = calendar.get(exitIdx);
                PriceBar in = sb.get(entry);
                PriceBar out = sb.get(exit);
                if (in == null || out == null || in.open() <= 0) {
                    outcomes.add(new Outcome(h, "MISSING", entry, exit, null, null, null, null, null));
                    continue;
                }
                double ret = (out.close() / in.open() - 1) * 100;
                double bret = (bench.get(exit).close() / bench.get(entry).open() - 1) * 100;
                outcomes.add(new Outcome(h, "SCORED", entry, exit, in.open(), out.close(), ret, bret, ret - bret));
            }
            results.add(new PickResult(p.scanRunId(), p.ticker(), p.asOf(), p.state(), p.canSlimScore(), p.regime(),
                    qualified, p.hasReport(), List.copyOf(outcomes)));
        }

        List<PickResult> qualified = results.stream().filter(PickResult::qualified).toList();
        List<PickResult> notQualified = results.stream().filter(r -> !r.qualified()).toList();
        List<String> notes = new ArrayList<>();
        notes.add("Returns are before trading costs: entry at the next session's open, exit at the close.");
        notes.add("Past results do not predict future ones.");
        notes.add("Splitting results into many groups will show some groups that did well by luck.");
        if (calendar.isEmpty()) {
            notes.add("No stored " + benchmarkSymbol + " prices yet, so every window is pending.");
        }
        List<PickResult> newestFirst = new ArrayList<>(results);
        newestFirst.sort(Comparator.comparing(PickResult::asOf).reversed().thenComparing(PickResult::ticker));
        return new Report(benchmarkSymbol, calendar.isEmpty() ? null : calendar.get(calendar.size() - 1), HORIZONS,
                StatMethods.MIN_SAMPLE, stats(qualified), stats(notQualified),
                groups(qualified, PickResult::state, STATE_ORDER),
                groups(qualified, r -> band(r.canSlimScore()), BAND_ORDER),
                groups(qualified, PickResult::regime, REGIME_ORDER), List.copyOf(newestFirst), List.copyOf(notes));
    }

    static String band(double canSlim) {
        if (canSlim >= 80) {
            return "80+";
        }
        if (canSlim >= 70) {
            return "70–79";
        }
        return canSlim >= 60 ? "60–69" : "below 60";
    }

    private static List<Group> groups(List<PickResult> rs, Function<PickResult, String> keyOf, List<String> order) {
        Map<String, List<PickResult>> by = new LinkedHashMap<>();
        for (PickResult r : rs) {
            by.computeIfAbsent(keyOf.apply(r) == null ? "UNKNOWN" : keyOf.apply(r), k -> new ArrayList<>()).add(r);
        }
        List<String> keys = new ArrayList<>(by.keySet());
        keys.sort(Comparator.comparingInt((String k) -> order.contains(k) ? order.indexOf(k) : order.size())
                .thenComparing(Comparator.naturalOrder()));
        return keys.stream().map(k -> new Group(k, stats(by.get(k)))).toList();
    }

    private static List<HorizonStats> stats(List<PickResult> rs) {
        List<HorizonStats> out = new ArrayList<>();
        for (int i = 0; i < HORIZONS.size(); i++) {
            int h = HORIZONS.get(i);
            int pending = 0, missing = 0, repeats = 0;
            List<Double> ret = new ArrayList<>(), bench = new ArrayList<>(), excess = new ArrayList<>();
            List<String> clusters = new ArrayList<>();
            for (PickResult r : rs) {
                Outcome o = r.outcomes().get(i);
                switch (o.status()) {
                    case "PENDING" -> pending++;
                    case "MISSING" -> missing++;
                    case "REPEAT" -> repeats++;
                    default -> {
                        ret.add(o.returnPct());
                        bench.add(o.benchmarkReturnPct());
                        excess.add(o.excessPct());
                        clusters.add(r.asOf().toString());
                    }
                }
            }
            int n = ret.size();
            if (n < StatMethods.MIN_SAMPLE) {
                out.add(new HorizonStats(h, n, pending, missing, repeats, null, null, null, null, null, null, null,
                        TOO_EARLY));
                continue;
            }
            double[] ci = StatMethods.clusterBootstrapCi95(excess, clusters, BOOTSTRAP_REPS);
            Double lo = Double.isNaN(ci[0]) ? null : ci[0];
            Double hi = Double.isNaN(ci[1]) ? null : ci[1];
            double avgExcess = StatMethods.mean(excess);
            long beat = excess.stream().filter(v -> v > 0).count();
            out.add(new HorizonStats(h, n, pending, missing, repeats, StatMethods.mean(ret), median(ret),
                    StatMethods.mean(bench), avgExcess, lo, hi, beat * 100.0 / n,
                    StatMethods.classify(n, avgExcess, lo, hi, null).name()));
        }
        return out;
    }

    private static Double median(List<Double> v) {
        List<Double> s = new ArrayList<>(v);
        s.sort(Comparator.naturalOrder());
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }

    private static Map<LocalDate, PriceBar> index(List<PriceBar> bars) {
        Map<LocalDate, PriceBar> m = new HashMap<>();
        if (bars != null) {
            bars.forEach(b -> m.put(b.date(), b));
        }
        return m;
    }

    /** Index of the first calendar session strictly after {@code date}, or -1 when there is none yet. */
    private static int firstAfter(List<LocalDate> calendar, LocalDate date) {
        int lo = 0, hi = calendar.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (calendar.get(mid).isAfter(date)) {
                hi = mid;
            } else {
                lo = mid + 1;
            }
        }
        return lo < calendar.size() ? lo : -1;
    }
}
