package com.lhakpa.stock_analyzer11102026.analysis.momentum;

import com.lhakpa.stock_analyzer11102026.analysis.validation.StatMethods;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Monthly momentum portfolio backtest, separate from the single-stock {@code BacktestEngine}.
 * The rules are fixed before looking at results ({@link Rules#DEFAULT}); tests use smaller numbers only so the
 * arithmetic can be worked by hand.
 * <ul>
 *   <li>Rank after the close on the last session of each month (the benchmark's calendar); trade at the next
 *       session's open.</li>
 *   <li>Momentum = close {@code skip} sessions ago / close {@code lookback} sessions ago − 1, skipping the most
 *       recent month. Ties go to the alphabetically first symbol.</li>
 *   <li>Eligible: close at least {@code minPrice} on ranking day, both momentum closes present, and in the top
 *       {@code liquidTop} by average dollar volume over the {@code dollarVolumeSessions} sessions up to ranking
 *       day. Only data dated on or before ranking day is used.</li>
 *   <li>Hold the top {@code top}, equal weight; sell what drops out and rebalance the rest. With fewer eligible
 *       stocks, hold those.</li>
 *   <li>Market filter (one version only): if the benchmark closes below its {@code filterSma}-session average on
 *       ranking day, hold cash, which earns nothing, for the next month.</li>
 *   <li>Costs: {@code costBps + slippageBps} on every dollar bought or sold.</li>
 *   <li>A held stock with no bar on a session has stopped trading: it is sold at its last known close.</li>
 * </ul>
 */
public final class MomentumBacktest {

    public record Rules(int skipSessions, int lookbackSessions, int top, double minPrice, int liquidTop,
                        int dollarVolumeSessions, int filterSma, double costBps, double slippageBps,
                        double outOfSampleFraction) {
        public static final Rules DEFAULT = new Rules(21, 252, 20, 5.0, 500, 60, 200, 5.0, 5.0, 0.30);

        double costRate() {
            return (costBps + slippageBps) / 10_000.0;
        }
    }

    public static final String WITH_FILTER = "Momentum with market filter";
    public static final String NO_FILTER = "Momentum without filter";
    public static final String EQUAL_WEIGHT = "Equal-weight eligible stocks";
    public static final String TOO_EARLY = "TOO_EARLY_TO_TELL";
    private static final int BOOTSTRAP_REPS = 2000;

    private MomentumBacktest() { }

    public record Ranked(int rank, String symbol, double momentumPct, double close, double avgDollarVolume) { }

    /** A ranking on one day; {@code belowFilter} = the benchmark closed below its long average. */
    public record Ranking(LocalDate date, boolean belowFilter, Double benchmarkClose, Double benchmarkSma,
                          int eligible, List<Ranked> top) { }

    /** Month-end portfolio value, starting at 100. */
    public record Point(LocalDate date, double value) { }

    /** Percent values. Null when the segment has no months. */
    public record Metrics(int months, Double yearlyReturnPct, Double worstDropPct, Double volatilityPct,
                          Double sharpe, Double avgMonthlyTurnoverPct, Double totalCostsPct,
                          Double pctMonthsAheadOfBenchmark, Double pctTimeInCash) { }

    public record Version(String name, List<Point> curve, Metrics all, Metrics inSample, Metrics outOfSample) { }

    /** A stock sold because it stopped trading. */
    public record Delisted(String version, String symbol, LocalDate lastBar, double soldAt) { }

    public record Report(Rules rules, String benchmark, LocalDate from, LocalDate to, int months,
                         int inSampleMonths, int outOfSampleMonths, LocalDate outOfSampleFrom,
                         List<Version> versions, String verdict, Double oosAvgMonthlyExcessPct,
                         Double oosExcessCi95LoPct, Double oosExcessCi95HiPct, int monthsWithFewerThanTop,
                         List<Delisted> stoppedTrading, List<String> notes) { }

    /** Prepared prices: the benchmark calendar and each stock's bars by date. */
    static final class Data {
        final List<LocalDate> calendar = new ArrayList<>();
        final double[] benchOpen;
        final double[] benchClose;
        final Map<String, Map<LocalDate, PriceBar>> bars = new LinkedHashMap<>();

        Data(Map<String, List<PriceBar>> stocks, List<PriceBar> benchmark) {
            List<PriceBar> b = new ArrayList<>(benchmark);
            b.sort(Comparator.comparing(PriceBar::date));
            benchOpen = new double[b.size()];
            benchClose = new double[b.size()];
            for (int i = 0; i < b.size(); i++) {
                calendar.add(b.get(i).date());
                benchOpen[i] = b.get(i).open();
                benchClose[i] = b.get(i).close();
            }
            stocks.keySet().stream().sorted().forEach(s -> {
                Map<LocalDate, PriceBar> m = new HashMap<>();
                stocks.get(s).forEach(x -> m.put(x.date(), x));
                bars.put(s, m);
            });
        }

        PriceBar bar(String s, int i) {
            return bars.get(s).get(calendar.get(i));
        }
    }

    /** Ranking as of calendar index {@code i}, from data dated on or before that session only. */
    static Ranking rank(Data d, int i, Rules r) {
        LocalDate day = d.calendar.get(i);
        Double sma = null;
        if (i + 1 >= r.filterSma()) {
            double sum = 0;
            for (int k = i - r.filterSma() + 1; k <= i; k++) {
                sum += d.benchClose[k];
            }
            sma = sum / r.filterSma();
        }
        boolean below = sma != null && d.benchClose[i] < sma;
        if (i < r.lookbackSessions()) {
            return new Ranking(day, below, d.benchClose[i], sma, 0, List.of());
        }
        record Candidate(String symbol, double close, double adv, double momentum) { }
        List<Candidate> eligible = new ArrayList<>();
        for (String s : d.bars.keySet()) {
            PriceBar today = d.bar(s, i);
            PriceBar recent = d.bar(s, i - r.skipSessions());
            PriceBar old = d.bar(s, i - r.lookbackSessions());
            if (today == null || recent == null || old == null || today.close() < r.minPrice() || old.close() <= 0) {
                continue;
            }
            double dv = 0;
            int n = 0;
            for (int k = Math.max(0, i - r.dollarVolumeSessions() + 1); k <= i; k++) {
                PriceBar b = d.bar(s, k);
                if (b != null) {
                    dv += b.close() * b.volume();
                    n++;
                }
            }
            if (n == 0) {
                continue;
            }
            eligible.add(new Candidate(s, today.close(), dv / n, recent.close() / old.close() - 1));
        }
        eligible.sort(Comparator.comparingDouble(Candidate::adv).reversed().thenComparing(Candidate::symbol));
        List<Candidate> liquid = eligible.subList(0, Math.min(r.liquidTop(), eligible.size()));
        List<Candidate> byMomentum = new ArrayList<>(liquid);
        byMomentum.sort(Comparator.comparingDouble(Candidate::momentum).reversed().thenComparing(Candidate::symbol));
        List<Ranked> top = new ArrayList<>();
        for (int k = 0; k < byMomentum.size(); k++) {
            Candidate c = byMomentum.get(k);
            top.add(new Ranked(k + 1, c.symbol(), c.momentum() * 100, c.close(), c.adv()));
        }
        return new Ranking(day, below, d.benchClose[i], sma, liquid.size(), top);
    }

    /** Today's ranking (the latest session), full eligible list ranked; callers show the top. */
    public static Ranking latest(Map<String, List<PriceBar>> stocks, List<PriceBar> benchmark, Rules r) {
        Data d = new Data(stocks, benchmark);
        if (d.calendar.isEmpty()) {
            return new Ranking(null, false, null, null, 0, List.of());
        }
        Ranking all = rank(d, d.calendar.size() - 1, r);
        return new Ranking(all.date(), all.belowFilter(), all.benchmarkClose(), all.benchmarkSma(), all.eligible(),
                all.top().subList(0, Math.min(r.top(), all.top().size())));
    }

    /** Indices of month-end sessions that have a next session to trade on. */
    static List<Integer> rankDays(List<LocalDate> cal) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i + 1 < cal.size(); i++) {
            if (cal.get(i).getMonth() != cal.get(i + 1).getMonth() || cal.get(i).getYear() != cal.get(i + 1).getYear()) {
                out.add(i);
            }
        }
        return out;
    }

    /** One month of one version: from one ranking day's close to the next. */
    record Month(LocalDate end, double returnPct, double turnoverPct, double costPct, boolean inCash) { }

    /** Portfolio state of one version. */
    static final class Book {
        final String name;
        double cash = 100;
        final Map<String, Double> shares = new LinkedHashMap<>();
        final Map<String, Double> lastClose = new HashMap<>();
        final Map<String, LocalDate> lastDate = new HashMap<>();

        Book(String name) {
            this.name = name;
        }

        double value(Data d, int i, boolean atOpen) {
            double v = cash;
            for (var e : shares.entrySet()) {
                PriceBar b = d.bar(e.getKey(), i);
                double px = b == null ? lastClose.get(e.getKey()) : atOpen ? b.open() : b.close();
                v += e.getValue() * px;
            }
            return v;
        }
    }

    public static Report run(Map<String, List<PriceBar>> stocks, List<PriceBar> benchmarkBars, String benchmark,
                             Rules r) {
        Data d = new Data(stocks, benchmarkBars);
        List<Integer> allRankDays = rankDays(d.calendar);
        List<Integer> rankDays = allRankDays.stream().filter(i -> i >= r.lookbackSessions()).toList();
        List<String> notes = baseNotes(r, benchmark);
        if (rankDays.size() < 2) {
            notes.add(0, "Not enough price history: ranking needs " + r.lookbackSessions()
                    + " sessions before the first month, and at least two months after that.");
            return new Report(r, benchmark, d.calendar.isEmpty() ? null : d.calendar.get(0),
                    d.calendar.isEmpty() ? null : d.calendar.get(d.calendar.size() - 1), 0, 0, 0, null, List.of(),
                    TOO_EARLY, null, null, null, 0, List.of(), notes);
        }

        Book filtered = new Book(WITH_FILTER);
        Book plain = new Book(NO_FILTER);
        Book spy = new Book(benchmark);
        Book equal = new Book(EQUAL_WEIGHT);
        List<Book> books = List.of(filtered, plain, spy, equal);
        Map<Book, List<Month>> months = new LinkedHashMap<>();
        Map<Book, List<Point>> curves = new LinkedHashMap<>();
        books.forEach(b -> {
            months.put(b, new ArrayList<>());
            curves.put(b, new ArrayList<>(List.of(new Point(d.calendar.get(rankDays.get(0)), 100))));
        });
        List<Delisted> delisted = new ArrayList<>();
        int fewer = 0;

        for (int m = 0; m + 1 < rankDays.size(); m++) {
            int rankDay = rankDays.get(m);
            int nextRankDay = rankDays.get(m + 1);
            Ranking ranking = rank(d, rankDay, r);
            List<String> top = ranking.top().stream().limit(r.top()).map(Ranked::symbol).toList();
            if (top.size() < r.top()) {
                fewer++;
            }
            List<String> all = ranking.top().stream().map(Ranked::symbol).sorted().toList();
            Map<Book, double[]> start = new HashMap<>();
            for (Book b : books) {
                start.put(b, new double[]{b == spy ? spyValue(spy, d, rankDay) : b.value(d, rankDay, false), 0, 0});
            }
            int trade = rankDay + 1;
            for (Book b : List.of(filtered, plain, equal)) {
                sellStopped(b, d, trade, r, start.get(b), delisted); // before trading, so it is logged
            }
            rebalance(filtered, d, trade, ranking.belowFilter() ? List.of() : top, r, start.get(filtered));
            rebalance(plain, d, trade, top, r, start.get(plain));
            rebalance(equal, d, trade, all, r, start.get(equal));
            if (m == 0) {
                buyBenchmark(spy, d, trade, r, start.get(spy));
            }
            for (int i = trade; i <= nextRankDay; i++) {
                for (Book b : List.of(filtered, plain, equal)) {
                    if (i > trade) {
                        sellStopped(b, d, i, r, start.get(b), delisted);
                    }
                    markCloses(b, d, i);
                }
            }
            for (Book b : books) {
                double[] s = start.get(b);
                double end = b == spy ? spyValue(spy, d, nextRankDay) : b.value(d, nextRankDay, false);
                boolean cash = b != spy && b.shares.isEmpty();
                months.get(b).add(new Month(d.calendar.get(nextRankDay), (end / s[0] - 1) * 100,
                        s[1] / s[0] * 100, s[2] / s[0] * 100, cash));
                curves.get(b).add(new Point(d.calendar.get(nextRankDay), end));
            }
        }

        List<Month> bench = months.get(spy);
        int n = bench.size();
        int oos = (int) Math.round(n * r.outOfSampleFraction());
        int split = n - oos;
        List<Version> versions = new ArrayList<>();
        for (Book b : books) {
            List<Month> ms = months.get(b);
            versions.add(new Version(b.name, List.copyOf(curves.get(b)), metrics(ms, bench, b == spy),
                    metrics(ms.subList(0, split), bench.subList(0, split), b == spy),
                    metrics(ms.subList(split, n), bench.subList(split, n), b == spy)));
        }

        List<Double> excess = new ArrayList<>();
        List<String> clusters = new ArrayList<>();
        List<Month> fm = months.get(filtered);
        for (int k = split; k < n; k++) {
            excess.add(fm.get(k).returnPct() - bench.get(k).returnPct());
            clusters.add(fm.get(k).end().toString());
        }
        String verdict = TOO_EARLY;
        Double avg = null, lo = null, hi = null;
        if (excess.size() >= StatMethods.MIN_SAMPLE) {
            avg = StatMethods.mean(excess);
            double[] ci = StatMethods.clusterBootstrapCi95(excess, clusters, BOOTSTRAP_REPS);
            lo = Double.isNaN(ci[0]) ? null : ci[0];
            hi = Double.isNaN(ci[1]) ? null : ci[1];
            verdict = StatMethods.classify(excess.size(), avg, lo, hi, null).name();
        } else {
            notes.add(0, "Too early to tell: the out-of-sample test has " + excess.size() + " months; "
                    + StatMethods.MIN_SAMPLE + " are needed.");
        }
        if (fewer > 0) {
            notes.add(fewer + " month(s) had fewer than " + r.top() + " eligible stocks; those months held fewer.");
        }
        return new Report(r, benchmark, d.calendar.get(rankDays.get(0)), d.calendar.get(rankDays.get(n)), n, split,
                oos, oos == 0 ? null : fm.get(split).end(), List.copyOf(versions), verdict, avg, lo, hi, fewer,
                List.copyOf(delisted), List.copyOf(notes));
    }

    static List<String> baseNotes(Rules r, String benchmark) {
        List<String> notes = new ArrayList<>();
        notes.add("Survivor limit: the stored stocks are mostly ones that still trade today. Companies that failed are "
                + "missing, which makes these results look better than real life.");
        notes.add(String.format("After costs: %.0f bps cost and %.0f bps slippage on every dollar bought or sold.",
                r.costBps(), r.slippageBps()));
        notes.add("Rules were fixed before any results were seen and are not tuned afterwards.");
        notes.add("Cash earns nothing. " + benchmark + " is bought once and held.");
        notes.add("Historical simulation only; not a prediction or a suggestion to trade.");
        return notes;
    }

    /** Trade to equal weights in {@code targets} at the open of session {@code i}; costs come out of cash. */
    static void rebalance(Book b, Data d, int i, List<String> targets, Rules r, double[] month) {
        List<String> tradable = targets.stream().filter(s -> d.bar(s, i) != null && d.bar(s, i).open() > 0).toList();
        double value = b.value(d, i, true);
        Map<String, Double> current = new HashMap<>();
        for (var e : b.shares.entrySet()) {
            PriceBar bar = d.bar(e.getKey(), i);
            current.put(e.getKey(), e.getValue() * (bar == null ? b.lastClose.get(e.getKey()) : bar.open()));
        }
        double firstTarget = tradable.isEmpty() ? 0 : value / tradable.size();
        double traded = 0;
        for (String s : current.keySet()) {
            traded += Math.abs((tradable.contains(s) ? firstTarget : 0) - current.get(s));
        }
        for (String s : tradable) {
            if (!current.containsKey(s)) {
                traded += firstTarget;
            }
        }
        double cost = traded * r.costRate();
        double target = tradable.isEmpty() ? 0 : (value - cost) / tradable.size();
        b.shares.clear();
        b.cash = value - cost - target * tradable.size();
        for (String s : tradable) {
            b.shares.put(s, target / d.bar(s, i).open());
        }
        month[1] += traded;
        month[2] += cost;
    }

    static void buyBenchmark(Book b, Data d, int i, Rules r, double[] month) {
        double value = b.cash;
        double cost = value * r.costRate();
        b.shares.put("__BENCH__", (value - cost) / d.benchOpen[i]);
        b.cash = 0;
        month[1] += value;
        month[2] += cost;
    }

    static double spyValue(Book b, Data d, int i) {
        return b.cash + b.shares.getOrDefault("__BENCH__", 0.0) * d.benchClose[i];
    }

    /** Sell, at its last known close, any held stock with no bar on session {@code i}. */
    static void sellStopped(Book b, Data d, int i, Rules r, double[] month, List<Delisted> log) {
        for (String s : new ArrayList<>(b.shares.keySet())) {
            if (d.bar(s, i) == null) {
                double px = b.lastClose.getOrDefault(s, 0.0);
                double proceeds = b.shares.remove(s) * px;
                double cost = proceeds * r.costRate();
                b.cash += proceeds - cost;
                month[1] += proceeds;
                month[2] += cost;
                log.add(new Delisted(b.name, s, b.lastDate.get(s), px));
            }
        }
    }

    static void markCloses(Book b, Data d, int i) {
        for (String s : b.shares.keySet()) {
            PriceBar bar = d.bar(s, i);
            if (bar != null) {
                b.lastClose.put(s, bar.close());
                b.lastDate.put(s, bar.date());
            }
        }
    }

    static Metrics metrics(List<Month> ms, List<Month> bench, boolean isBenchmark) {
        int n = ms.size();
        if (n == 0) {
            return new Metrics(0, null, null, null, null, null, null, null, null);
        }
        double growth = 1, peak = 1, worst = 0, sum = 0, sumSq = 0, turnover = 0, costs = 0;
        int ahead = 0, cash = 0;
        for (int k = 0; k < n; k++) {
            Month m = ms.get(k);
            double ret = m.returnPct() / 100;
            growth *= 1 + ret;
            peak = Math.max(peak, growth);
            worst = Math.min(worst, growth / peak - 1);
            sum += ret;
            sumSq += ret * ret;
            turnover += m.turnoverPct();
            costs += m.costPct();
            if (m.returnPct() > bench.get(k).returnPct()) {
                ahead++;
            }
            if (m.inCash()) {
                cash++;
            }
        }
        double mean = sum / n;
        double sd = n < 2 ? Double.NaN : Math.sqrt(Math.max(0, (sumSq - n * mean * mean) / (n - 1)));
        Double vol = Double.isNaN(sd) ? null : sd * Math.sqrt(12) * 100;
        Double sharpe = Double.isNaN(sd) || sd == 0 ? null : mean / sd * Math.sqrt(12);
        return new Metrics(n, (Math.pow(growth, 12.0 / n) - 1) * 100, worst * 100, vol, sharpe, turnover / n, costs,
                isBenchmark ? null : ahead * 100.0 / n, cash * 100.0 / n);
    }
}
