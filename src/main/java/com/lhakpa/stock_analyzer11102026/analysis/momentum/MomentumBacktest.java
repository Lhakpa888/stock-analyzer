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
import java.util.Set;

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
 * {@link #runBook} adds the steps of the book <i>Quantitative Momentum</i> (Gray and Vogel, 2016) as options on the
 * same engine; see {@link BookRules}. {@link #run} and its results are unchanged.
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

    /**
     * The book version's extra rules, fixed before any results were seen.
     * <ol>
     *   <li>Start from the Task 15 eligible stocks and keep those with a bar on every one of the last
     *       {@code max(lookback, betaSessions)} sessions up to ranking day (a full year of history).</li>
     *   <li>Remove the {@code betaCutPct}% with the highest beta to the benchmark (daily returns over the last
     *       {@code betaSessions} sessions), rounded down. Ties: the alphabetically first symbol counts as higher.</li>
     *   <li>Rank by the Task 15 momentum return and keep the top {@code topPct}%, rounded up, then drop any whose
     *       return is not positive.</li>
     *   <li>Smoothness over the momentum window (close {@code lookback} sessions ago to close {@code skip} sessions
     *       ago): percent of down days minus percent of up days, flat days counting as neither. Lower is smoother.
     *       Keep the smoothest {@code smoothKeepFraction}, rounded up. Ties: higher momentum, then symbol.</li>
     *   <li>Hold what is left at equal weight. Rank after the last close of each month in {@code rebalanceMonths},
     *       trade at the next session's open, hold until the next ranking. No market filter.</li>
     * </ol>
     */
    public record BookRules(int betaSessions, double betaCutPct, double topPct, double smoothKeepFraction,
                            Set<java.time.Month> rebalanceMonths) {
        public static final BookRules DEFAULT = new BookRules(252, 10, 10, 0.5,
                Set.of(java.time.Month.FEBRUARY, java.time.Month.MAY, java.time.Month.AUGUST,
                        java.time.Month.NOVEMBER));
    }

    public static final String BOOK = "Book momentum";
    public static final String BOOK_NO_SMOOTH = "Book momentum without the smoothness step";
    /** Every strategy version tested on this data so far (Tasks 15 and 17); baselines are not counted. */
    public static final List<String> VERSIONS_TRIED = List.of(WITH_FILTER, NO_FILTER, BOOK, BOOK_NO_SMOOTH);

    public static final String NO_FULL_HISTORY = "Less than a full year of price history";
    public static final String HIGH_BETA = "Among the highest-beta 10%";
    public static final String NOT_TOP = "Not in the top 10% by momentum";
    public static final String NOT_POSITIVE = "Momentum return not positive";
    public static final String NOT_SMOOTH = "In the less smooth half";

    /** One eligible stock on a book ranking day. {@code removedBy} is null for a held stock. */
    public record BookCandidate(String symbol, double momentumPct, double close, Double beta, Double smoothness,
                                String removedBy) { }

    /**
     * A book ranking: counts after each step, the stocks held (smoothest first), the stocks the version without the
     * smoothness step holds, and every eligible stock that was removed, with the step that removed it.
     */
    public record BookRanking(LocalDate date, int eligible, int withFullHistory, int afterBeta, int afterMomentum,
                              List<BookCandidate> held, List<String> heldWithoutSmoothness,
                              List<BookCandidate> removed) { }

    /** A version of the book comparison, with how many times it rebalanced. */
    public record BookVersion(Version version, int rebalances, Double avgHoldings) { }

    /** One verdict: the book version against another version, out of sample, monthly, after costs. */
    public record Comparison(String against, String verdict, Double oosAvgMonthlyExcessPct, Double oosCi95LoPct,
                             Double oosCi95HiPct, int oosMonths, int oosRebalances) { }

    public record BookReport(Rules rules, BookRules bookRules, String benchmark, LocalDate from, LocalDate to,
                             int months, int rebalances, int inSampleMonths, int outOfSampleMonths,
                             LocalDate outOfSampleFrom, List<BookVersion> versions, List<Comparison> verdicts,
                             int versionsTried, List<String> versionsTriedNames, int rebalancesWithNoStocks,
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

    // ── Book version (Quantitative Momentum) ─────────────────────────────────────────────────────────────────

    /** Sessions of history a stock needs on ranking day, counted back from it. */
    static int fullHistory(Rules r, BookRules b) {
        return Math.max(r.lookbackSessions(), b.betaSessions());
    }

    /** Beta of {@code s} to the benchmark from daily close-to-close returns ending at session {@code i}. */
    static double beta(Data d, String s, int i, int sessions) {
        double sx = 0, sy = 0, sxx = 0, sxy = 0;
        for (int k = i - sessions + 1; k <= i; k++) {
            double x = d.benchClose[k] / d.benchClose[k - 1] - 1;
            double y = d.bar(s, k).close() / d.bar(s, k - 1).close() - 1;
            sx += x;
            sy += y;
            sxx += x * x;
            sxy += x * y;
        }
        double var = sxx - sx * sx / sessions;
        return var == 0 ? 0 : (sxy - sx * sy / sessions) / var;
    }

    /**
     * Percent of down days minus percent of up days over the momentum window: daily returns from the close
     * {@code lookback} sessions ago to the close {@code skip} sessions ago. Flat days count as neither.
     */
    static double smoothness(Data d, String s, int i, Rules r) {
        int up = 0, down = 0, days = 0;
        for (int k = i - r.lookbackSessions() + 1; k <= i - r.skipSessions(); k++) {
            double prev = d.bar(s, k - 1).close();
            double now = d.bar(s, k).close();
            days++;
            if (now > prev) {
                up++;
            } else if (now < prev) {
                down++;
            }
        }
        return days == 0 ? 0 : (down - up) * 100.0 / days;
    }

    /** Book ranking as of calendar index {@code i}, from data dated on or before that session only. */
    static BookRanking bookRank(Data d, int i, Rules r, BookRules b) {
        int need = fullHistory(r, b);
        LocalDate day = d.calendar.get(i);
        List<Ranked> base = rank(d, i, r).top();
        if (i < need) {
            return new BookRanking(day, base.size(), 0, 0, 0, List.of(), List.of(), List.of());
        }
        List<BookCandidate> removed = new ArrayList<>();
        List<BookCandidate> full = new ArrayList<>();
        for (Ranked c : base) {
            boolean complete = true;
            for (int k = i - need; k <= i && complete; k++) {
                complete = d.bar(c.symbol(), k) != null && d.bar(c.symbol(), k).close() > 0;
            }
            if (!complete) {
                removed.add(new BookCandidate(c.symbol(), c.momentumPct(), c.close(), null, null, NO_FULL_HISTORY));
            } else {
                full.add(new BookCandidate(c.symbol(), c.momentumPct(), c.close(),
                        beta(d, c.symbol(), i, b.betaSessions()), smoothness(d, c.symbol(), i, r), null));
            }
        }
        List<BookCandidate> byBeta = new ArrayList<>(full);
        byBeta.sort(Comparator.comparingDouble((BookCandidate c) -> c.beta()).reversed()
                .thenComparing(BookCandidate::symbol));
        int cut = (int) Math.floor(full.size() * b.betaCutPct() / 100.0);
        Set<String> highBeta = new java.util.HashSet<>();
        byBeta.subList(0, cut).forEach(c -> highBeta.add(c.symbol()));
        List<BookCandidate> afterBeta = new ArrayList<>();
        for (BookCandidate c : full) { // still in momentum order
            if (highBeta.contains(c.symbol())) {
                removed.add(with(c, HIGH_BETA));
            } else {
                afterBeta.add(c);
            }
        }
        int keep = (int) Math.ceil(afterBeta.size() * b.topPct() / 100.0);
        List<BookCandidate> winners = new ArrayList<>();
        for (int k = 0; k < afterBeta.size(); k++) {
            BookCandidate c = afterBeta.get(k);
            if (k >= keep) {
                removed.add(with(c, NOT_TOP));
            } else if (c.momentumPct() <= 0) {
                removed.add(with(c, NOT_POSITIVE));
            } else {
                winners.add(c);
            }
        }
        List<BookCandidate> bySmooth = new ArrayList<>(winners);
        bySmooth.sort(Comparator.comparingDouble((BookCandidate c) -> c.smoothness())
                .thenComparing(Comparator.comparingDouble(BookCandidate::momentumPct).reversed())
                .thenComparing(BookCandidate::symbol));
        int smooth = (int) Math.ceil(winners.size() * b.smoothKeepFraction());
        List<BookCandidate> held = new ArrayList<>(bySmooth.subList(0, smooth));
        bySmooth.subList(smooth, bySmooth.size()).forEach(c -> removed.add(with(c, NOT_SMOOTH)));
        return new BookRanking(day, base.size(), full.size(), afterBeta.size(), winners.size(), List.copyOf(held),
                winners.stream().map(BookCandidate::symbol).toList(), List.copyOf(removed));
    }

    private static BookCandidate with(BookCandidate c, String reason) {
        return new BookCandidate(c.symbol(), c.momentumPct(), c.close(), c.beta(), c.smoothness(), reason);
    }

    /** Today's book ranking (the latest session). A list only: no orders are placed or suggested. */
    public static BookRanking latestBook(Map<String, List<PriceBar>> stocks, List<PriceBar> benchmark, Rules r,
                                         BookRules b) {
        Data d = new Data(stocks, benchmark);
        if (d.calendar.isEmpty()) {
            return new BookRanking(null, 0, 0, 0, 0, List.of(), List.of(), List.of());
        }
        return bookRank(d, d.calendar.size() - 1, r, b);
    }

    /** Month-end ranking days in the book's rebalance months, with enough history to rank. */
    static List<Integer> bookRankDays(List<LocalDate> cal, Rules r, BookRules b) {
        int need = fullHistory(r, b);
        return rankDays(cal).stream()
                .filter(i -> i >= need && b.rebalanceMonths().contains(cal.get(i).getMonth())).toList();
    }

    /**
     * Five versions over the same months, from the first book ranking day: the book version, the book version
     * without the smoothness step, plain monthly momentum without the market filter, the equal-weight mix and the
     * benchmark. Returns are measured month by month for all five; the book versions trade only on their ranking
     * days. The final {@code outOfSampleFraction} of months is held out.
     */
    public static BookReport runBook(Map<String, List<PriceBar>> stocks, List<PriceBar> benchmarkBars,
                                     String benchmark, Rules r, BookRules b) {
        Data d = new Data(stocks, benchmarkBars);
        List<Integer> quarterDays = bookRankDays(d.calendar, r, b);
        List<String> notes = bookNotes(r, b, benchmark);
        if (quarterDays.size() < 2) {
            notes.add(0, "Not enough price history: the book ranking needs " + fullHistory(r, b)
                    + " sessions before its first ranking day, and two ranking days to measure one holding period.");
            return new BookReport(r, b, benchmark, d.calendar.isEmpty() ? null : d.calendar.get(0),
                    d.calendar.isEmpty() ? null : d.calendar.get(d.calendar.size() - 1), 0, 0, 0, 0, null,
                    List.of(), List.of(), VERSIONS_TRIED.size(), VERSIONS_TRIED, 0, List.of(), notes);
        }
        int first = quarterDays.get(0);
        Set<Integer> quarterSet = new java.util.HashSet<>(quarterDays);
        List<Integer> monthDays = rankDays(d.calendar).stream().filter(i -> i >= first).toList();

        Book book = new Book(BOOK);
        Book noSmooth = new Book(BOOK_NO_SMOOTH);
        Book plain = new Book(NO_FILTER);
        Book equal = new Book(EQUAL_WEIGHT);
        Book spy = new Book(benchmark);
        List<Book> books = List.of(book, noSmooth, plain, equal, spy);
        List<Book> stocksBooks = List.of(book, noSmooth, plain, equal);
        Map<Book, List<Month>> months = new LinkedHashMap<>();
        Map<Book, List<Point>> curves = new LinkedHashMap<>();
        Map<Book, int[]> rebalances = new HashMap<>();
        Map<Book, long[]> held = new HashMap<>();
        books.forEach(x -> {
            months.put(x, new ArrayList<>());
            curves.put(x, new ArrayList<>(List.of(new Point(d.calendar.get(first), 100))));
            rebalances.put(x, new int[1]);
            held.put(x, new long[1]);
        });
        List<Delisted> delisted = new ArrayList<>();
        List<String> period = new ArrayList<>(); // the book ranking day each month belongs to
        int empty = 0;
        LocalDate currentQuarter = null;

        for (int m = 0; m + 1 < monthDays.size(); m++) {
            int rankDay = monthDays.get(m);
            int next = monthDays.get(m + 1);
            Map<Book, double[]> start = new HashMap<>();
            for (Book x : books) {
                start.put(x, new double[]{x == spy ? spyValue(spy, d, rankDay) : x.value(d, rankDay, false), 0, 0});
            }
            int trade = rankDay + 1;
            for (Book x : stocksBooks) {
                sellStopped(x, d, trade, r, start.get(x), delisted);
            }
            Ranking ranking = rank(d, rankDay, r);
            rebalance(plain, d, trade, ranking.top().stream().limit(r.top()).map(Ranked::symbol).toList(), r,
                    start.get(plain));
            rebalance(equal, d, trade, ranking.top().stream().map(Ranked::symbol).sorted().toList(), r,
                    start.get(equal));
            rebalances.get(plain)[0]++;
            rebalances.get(equal)[0]++;
            if (quarterSet.contains(rankDay)) {
                BookRanking br = bookRank(d, rankDay, r, b);
                List<String> picks = br.held().stream().map(BookCandidate::symbol).sorted().toList();
                List<String> wide = br.heldWithoutSmoothness().stream().sorted().toList();
                rebalance(book, d, trade, picks, r, start.get(book));
                rebalance(noSmooth, d, trade, wide, r, start.get(noSmooth));
                rebalances.get(book)[0]++;
                rebalances.get(noSmooth)[0]++;
                held.get(book)[0] += book.shares.size();
                held.get(noSmooth)[0] += noSmooth.shares.size();
                if (picks.isEmpty()) {
                    empty++;
                }
                currentQuarter = d.calendar.get(rankDay);
            }
            held.get(plain)[0] += plain.shares.size();
            held.get(equal)[0] += equal.shares.size();
            if (m == 0) {
                buyBenchmark(spy, d, trade, r, start.get(spy));
                rebalances.get(spy)[0]++;
            }
            for (int i = trade; i <= next; i++) {
                for (Book x : stocksBooks) {
                    if (i > trade) {
                        sellStopped(x, d, i, r, start.get(x), delisted);
                    }
                    markCloses(x, d, i);
                }
            }
            for (Book x : books) {
                double[] s0 = start.get(x);
                double end = x == spy ? spyValue(spy, d, next) : x.value(d, next, false);
                boolean cash = x != spy && x.shares.isEmpty();
                months.get(x).add(new Month(d.calendar.get(next), (end / s0[0] - 1) * 100, s0[1] / s0[0] * 100,
                        s0[2] / s0[0] * 100, cash));
                curves.get(x).add(new Point(d.calendar.get(next), end));
            }
            period.add(currentQuarter.toString());
        }

        List<Month> bench = months.get(spy);
        int n = bench.size();
        int oos = (int) Math.round(n * r.outOfSampleFraction());
        int split = n - oos;
        List<BookVersion> versions = new ArrayList<>();
        for (Book x : books) {
            List<Month> ms = months.get(x);
            int reb = rebalances.get(x)[0];
            Double avgHeld = x == spy || reb == 0 ? null : held.get(x)[0] / (double) reb;
            versions.add(new BookVersion(new Version(x.name, List.copyOf(curves.get(x)), metrics(ms, bench, x == spy),
                    metrics(ms.subList(0, split), bench.subList(0, split), x == spy),
                    metrics(ms.subList(split, n), bench.subList(split, n), x == spy)), reb, avgHeld));
        }
        int oosStart = monthDays.get(split);
        int oosRebalances = (int) quarterDays.stream().filter(i -> i >= oosStart && i < monthDays.get(n)).count();
        List<Comparison> verdicts = List.of(
                compare(months.get(book), months.get(spy), benchmark, period, split, oosRebalances),
                compare(months.get(book), months.get(plain), NO_FILTER, period, split, oosRebalances));
        if (verdicts.get(0).verdict().equals(TOO_EARLY)) {
            notes.add(0, "Too early to tell: the out-of-sample test has " + oos + " months and " + oosRebalances
                    + " rebalances; " + StatMethods.MIN_SAMPLE + " months are needed.");
        }
        if (empty > 0) {
            notes.add(empty + " ranking day(s) left no stock after the book's steps; the book version held cash "
                    + "until the next ranking.");
        }
        return new BookReport(r, b, benchmark, d.calendar.get(first), d.calendar.get(monthDays.get(n)), n,
                rebalances.get(book)[0],
                split, oos, oos == 0 ? null : bench.get(split).end(), List.copyOf(versions), verdicts,
                VERSIONS_TRIED.size(), VERSIONS_TRIED, empty, List.copyOf(delisted), List.copyOf(notes));
    }

    /** Monthly out-of-sample excess of the book version over {@code other}, clustered by holding period. */
    static Comparison compare(List<Month> book, List<Month> other, String against, List<String> period, int split,
                              int oosRebalances) {
        List<Double> excess = new ArrayList<>();
        List<String> clusters = new ArrayList<>();
        for (int k = split; k < book.size(); k++) {
            excess.add(book.get(k).returnPct() - other.get(k).returnPct());
            clusters.add(period.get(k));
        }
        if (excess.size() < StatMethods.MIN_SAMPLE) {
            return new Comparison(against, TOO_EARLY, null, null, null, excess.size(), oosRebalances);
        }
        double avg = StatMethods.mean(excess);
        double[] ci = StatMethods.clusterBootstrapCi95(excess, clusters, BOOTSTRAP_REPS);
        Double lo = Double.isNaN(ci[0]) ? null : ci[0];
        Double hi = Double.isNaN(ci[1]) ? null : ci[1];
        return new Comparison(against, StatMethods.classify(excess.size(), avg, lo, hi, null).name(), avg, lo, hi,
                excess.size(), oosRebalances);
    }

    static List<String> bookNotes(Rules r, BookRules b, String benchmark) {
        List<String> notes = baseNotes(r, benchmark);
        notes.add("Versions tried on this data so far: " + VERSIONS_TRIED.size() + " (" + String.join(", ",
                VERSIONS_TRIED) + "). The more versions are tested, the more likely one wins by luck.");
        notes.add("Differences from the book: eligible stocks are the " + r.liquidTop() + " most-traded by dollar "
                + "volume, not the largest companies by market value; the book starts from about 1,000 large stocks "
                + "and holds about 50, this app holds about " + Math.round(r.liquidTop() * (1 - b.betaCutPct() / 100)
                * b.topPct() / 100 * b.smoothKeepFraction()) + ".");
        notes.add("The history is short and leaves out companies that failed. Rebalancing four times a year gives "
                + "only four decisions a year, so a short history proves very little.");
        notes.add("The book version has no " + benchmark + " " + r.filterSma() + "-session filter, as in the book.");
        return notes;
    }
}
