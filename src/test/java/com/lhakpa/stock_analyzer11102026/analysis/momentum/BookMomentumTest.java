package com.lhakpa.stock_analyzer11102026.analysis.momentum;

import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.BookCandidate;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.BookRanking;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.BookReport;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.BookRules;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.BookVersion;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.Rules;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktestTest.Prices;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.Month;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktestTest.JAN31;
import static com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktestTest.idx;
import static com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktestTest.sessions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Task 17A, the book version, with hand-worked numbers. Small rules keep the arithmetic checkable: momentum = close
 * 2 sessions ago / close 6 sessions ago − 1, beta over the last 6 sessions, $5 minimum, the 100 most-traded stocks,
 * 5 + 5 bps on every dollar traded. The calendar is every weekday from Wednesday 2025-01-01.
 */
class BookMomentumTest {

    static final Rules SMALL = new Rules(2, 6, 2, 5.0, 100, 3, 5, 5.0, 5.0, 0.30);
    static final Set<Month> QUARTERS = BookRules.DEFAULT.rebalanceMonths();
    /** Every step switched off but the one a test looks at. */
    static final BookRules KEEP_ALL = new BookRules(6, 0, 100, 1.0, QUARTERS);

    static final LocalDate FEB28 = LocalDate.of(2025, 2, 28);
    static final LocalDate MAR3 = LocalDate.of(2025, 3, 3);
    static final LocalDate MAR31 = LocalDate.of(2025, 3, 31);
    static final LocalDate MAY30 = LocalDate.of(2025, 5, 30);

    static LocalDate back(LocalDate day, int sessionsBack) {
        return sessions(400).get(idx(day) - sessionsBack);
    }

    BookRanking rankOn(Prices p, Map<String, List<PriceBar>> stocks, LocalDate day, BookRules b) {
        MomentumBacktest.Data d = new MomentumBacktest.Data(stocks, p.bars("SPY", null));
        return MomentumBacktest.bookRank(d, d.calendar.indexOf(day), SMALL, b);
    }

    static BookVersion version(BookReport r, String name) {
        return r.versions().stream().filter(v -> v.version().name().equals(name)).findFirst().orElseThrow();
    }

    static double firstMonth(BookReport r, String name) {
        List<MomentumBacktest.Point> c = version(r, name).version().curve();
        return (c.get(1).value() / c.get(0).value() - 1) * 100;
    }

    @Test
    void defaultRulesAreTheOnesInThePlan() {
        assertThat(BookRules.DEFAULT.betaSessions()).isEqualTo(252);
        assertThat(BookRules.DEFAULT.betaCutPct()).isEqualTo(10);
        assertThat(BookRules.DEFAULT.topPct()).isEqualTo(10);
        assertThat(BookRules.DEFAULT.smoothKeepFraction()).isEqualTo(0.5);
        assertThat(QUARTERS).containsExactlyInAnyOrder(Month.FEBRUARY, Month.MAY, Month.AUGUST, Month.NOVEMBER);
        assertThat(MomentumBacktest.fullHistory(Rules.DEFAULT, BookRules.DEFAULT)).isEqualTo(252);
    }

    @Test
    void smoothnessIsPercentDownDaysMinusPercentUpDaysAndFlatDaysCountAsNeither() {
        // the window is the 4 daily returns from the close 6 sessions back to the close 2 sessions back
        Prices p = new Prices(30).flat("SPY", 100).flat("AAA", 10)
                .set("AAA", back(JAN31, 5), 11.0, 11.0)   // up
                .set("AAA", back(JAN31, 4), 11.0, 11.0)   // flat
                .set("AAA", back(JAN31, 3), 10.5, 10.5)   // down
                .set("AAA", back(JAN31, 2), 12.0, 12.0)   // up
                .set("AAA", back(JAN31, 1), 5.0, 5.0)     // after the window: ignored
                .set("AAA", JAN31, 20.0, 20.0);           // after the window: ignored
        MomentumBacktest.Data d = new MomentumBacktest.Data(p.stocks("AAA"), p.bars("SPY", null));

        // 1 down, 2 up, 1 flat out of 4: 25% − 50% = −25
        assertThat(MomentumBacktest.smoothness(d, "AAA", d.calendar.indexOf(JAN31), SMALL))
                .isCloseTo(-25.0, within(1e-9));
    }

    @Test
    void ofTwoStocksWithTheSameReturnTheSmootherPathIsKept() {
        Prices p = new Prices(30).flat("SPY", 100).flat("JUMPY", 10).flat("SMOOTH", 10);
        double[] smooth = {10.5, 11, 11.5, 12};   // 4 up days: −100
        double[] jumpy = {9, 9, 9, 12};           // 1 down, 2 flat, 1 up: 0
        for (int k = 0; k < 4; k++) {
            p.set("SMOOTH", back(JAN31, 5 - k), smooth[k], smooth[k]);
            p.set("JUMPY", back(JAN31, 5 - k), jumpy[k], jumpy[k]);
        }
        p.from("SMOOTH", back(JAN31, 1), 12).from("JUMPY", back(JAN31, 1), 12);

        BookRanking k = rankOn(p, p.stocks("JUMPY", "SMOOTH"), JAN31, new BookRules(6, 0, 100, 0.5, QUARTERS));

        assertThat(k.afterMomentum()).isEqualTo(2);
        assertThat(k.held()).extracting(BookCandidate::symbol).containsExactly("SMOOTH");
        assertThat(k.held().get(0).momentumPct()).isCloseTo(20.0, within(1e-9));
        assertThat(k.held().get(0).smoothness()).isCloseTo(-100.0, within(1e-9));
        assertThat(k.heldWithoutSmoothness()).containsExactly("JUMPY", "SMOOTH"); // momentum tie: alphabetical
        assertThat(k.removed()).singleElement().satisfies(c -> {
            assertThat(c.symbol()).isEqualTo("JUMPY");
            assertThat(c.momentumPct()).isCloseTo(20.0, within(1e-9));
            assertThat(c.smoothness()).isCloseTo(0.0, within(1e-9));
            assertThat(c.removedBy()).isEqualTo(MomentumBacktest.NOT_SMOOTH);
        });
    }

    /** SPY alternates +2% and −1% a session; stock {@code i} moves {@code betas[i]} times SPY's return. */
    static Prices betaFamily(int n, String[] names, double[] betas) {
        Prices p = new Prices(n).flat("SPY", 100);
        for (String s : names) {
            p.flat(s, 10);
        }
        double spy = 100;
        double[] px = new double[names.length];
        java.util.Arrays.fill(px, 10);
        for (int i = 1; i < n; i++) {
            double x = i % 2 == 1 ? 0.02 : -0.01;
            spy *= 1 + x;
            p.set("SPY", p.cal.get(i), spy, spy);
            for (int k = 0; k < names.length; k++) {
                px[k] *= 1 + betas[k] * x;
                p.set(names[k], p.cal.get(i), px[k], px[k]);
            }
        }
        return p;
    }

    @Test
    void theHighestBetaTenPercentIsRemovedAndTiesGoAlphabetically() {
        String[] names = {"B05", "B06", "B07", "B08", "B09", "B10", "B11", "B12", "HIA", "HIB",
                "B04", "B03", "B02", "B01", "B00", "C05", "C06", "C07", "C08", "C09"};
        double[] betas = {0.5, 0.6, 0.7, 0.8, 0.9, 1.0, 1.1, 1.2, 1.6, 1.6,
                0.4, 0.3, 0.2, 0.1, 0.05, 0.55, 0.65, 0.75, 0.85, 0.95};
        Prices p = betaFamily(30, names, betas);

        BookRanking k = rankOn(p, p.stocks(names), JAN31, new BookRules(6, 10, 100, 1.0, QUARTERS));

        // 20 stocks: floor(10% × 20) = 2 removed, the two at beta 1.6
        assertThat(k.withFullHistory()).isEqualTo(20);
        assertThat(k.afterBeta()).isEqualTo(18);
        assertThat(k.removed()).extracting(BookCandidate::symbol).containsExactlyInAnyOrder("HIA", "HIB");
        assertThat(k.removed()).allSatisfy(c -> {
            assertThat(c.beta()).isCloseTo(1.6, within(1e-9));
            assertThat(c.removedBy()).isEqualTo(MomentumBacktest.HIGH_BETA);
        });
        assertThat(k.held()).filteredOn(c -> c.symbol().equals("B12")).singleElement()
                .satisfies(c -> assertThat(c.beta()).isCloseTo(1.2, within(1e-9)));

        // 10 stocks with one tie at the top: floor(10% × 10) = 1 removed, the alphabetically first
        String[] ten = {"B05", "B06", "B07", "B08", "B09", "B10", "B11", "B12", "HIA", "HIB"};
        BookRanking tie = rankOn(p, p.stocks(ten), JAN31, new BookRules(6, 10, 100, 1.0, QUARTERS));
        assertThat(tie.removed()).extracting(BookCandidate::symbol).containsExactly("HIA");
        assertThat(tie.held()).extracting(BookCandidate::symbol).contains("HIB");

        // 15 stocks: 10% is 1.5, rounded down to 1
        String[] fifteen = java.util.Arrays.copyOf(names, 15);
        BookRanking odd = rankOn(p, p.stocks(fifteen), JAN31, new BookRules(6, 10, 100, 1.0, QUARTERS));
        assertThat(odd.removed()).extracting(BookCandidate::symbol).containsExactly("HIA");
    }

    @Test
    void theTopTenPercentByMomentumIsKeptAndOnlyPositiveReturns() {
        Prices p = new Prices(30).flat("SPY", 100);
        String[] names = new String[12];
        for (int k = 0; k < 12; k++) {
            names[k] = "S" + (char) ('A' + k);
            p.flat(names[k], 10).from(names[k], back(JAN31, 2), 10 + k - 1.5); // returns −15% … +95%
        }
        BookRanking k = rankOn(p, p.stocks(names), JAN31, new BookRules(6, 0, 10, 1.0, QUARTERS));

        // ceil(10% × 12) = 2 kept: SL (+95%) and SK (+85%)
        assertThat(k.held()).extracting(BookCandidate::symbol).containsExactlyInAnyOrder("SL", "SK");
        assertThat(k.removed()).filteredOn(c -> c.removedBy().equals(MomentumBacktest.NOT_TOP)).hasSize(10);

        Prices down = new Prices(30).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10)
                .from("AAA", back(JAN31, 2), 9).from("BBB", back(JAN31, 2), 11);
        BookRanking neg = rankOn(down, down.stocks("AAA", "BBB"), JAN31, KEEP_ALL);
        assertThat(neg.held()).extracting(BookCandidate::symbol).containsExactly("BBB");
        assertThat(neg.removed()).singleElement().satisfies(c -> {
            assertThat(c.symbol()).isEqualTo("AAA");
            assertThat(c.removedBy()).isEqualTo(MomentumBacktest.NOT_POSITIVE);
        });
    }

    @Test
    void aStockMissingABarInTheLastYearIsNotEligible() {
        Prices p = new Prices(30).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10)
                .from("AAA", back(JAN31, 2), 11).from("BBB", back(JAN31, 2), 12);
        Map<String, List<PriceBar>> stocks = p.stocks("AAA", "BBB");
        LocalDate gap = back(JAN31, 4);
        stocks.put("BBB", stocks.get("BBB").stream().filter(b -> !b.date().equals(gap)).toList());

        BookRanking k = rankOn(p, stocks, JAN31, KEEP_ALL);

        assertThat(k.eligible()).isEqualTo(2);
        assertThat(k.withFullHistory()).isEqualTo(1);
        assertThat(k.held()).extracting(BookCandidate::symbol).containsExactly("AAA");
        assertThat(k.removed()).singleElement().satisfies(c -> {
            assertThat(c.symbol()).isEqualTo("BBB");
            assertThat(c.removedBy()).isEqualTo(MomentumBacktest.NO_FULL_HISTORY);
        });
    }

    @Test
    void aBookRankingUsesNoPricesAfterItsDay() {
        Prices p = new Prices(40).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10)
                .from("AAA", back(JAN31, 2), 11).from("BBB", back(JAN31, 2), 12);
        BookRanking before = rankOn(p, p.stocks("AAA", "BBB"), JAN31, new BookRules(6, 0, 100, 0.5, QUARTERS));

        p.from("AAA", LocalDate.of(2025, 2, 3), 500).set("SPY", LocalDate.of(2025, 2, 3), 50.0, 50.0);
        BookRanking after = rankOn(p, p.stocks("AAA", "BBB"), JAN31, new BookRules(6, 0, 100, 0.5, QUARTERS));

        assertThat(after).isEqualTo(before);
        assertThat(after.held()).extracting(BookCandidate::symbol).containsExactly("BBB");
    }

    @Test
    void ranksAfterTheLastCloseOfFebruaryMayAugustAndNovember() {
        List<LocalDate> cal = sessions(300);

        List<Integer> days = MomentumBacktest.bookRankDays(cal, SMALL, KEEP_ALL);

        assertThat(days.stream().map(cal::get).toList()).containsExactly(FEB28, MAY30,
                LocalDate.of(2025, 8, 29), LocalDate.of(2025, 11, 28));
        assertThat(cal.get(days.get(0) + 1)).isEqualTo(MAR3);
        // with the default rules the first ranking day needs 252 sessions of history first: Nov 28, 2025 is
        // session 237, so the first ranking day is the end of February 2026
        List<LocalDate> longer = sessions(330);
        assertThat(MomentumBacktest.bookRankDays(longer, Rules.DEFAULT, BookRules.DEFAULT))
                .extracting(longer::get).containsExactly(LocalDate.of(2026, 2, 27));
    }

    @Test
    void theBookVersionTradesOnlyOnItsRankingDaysAndTheFirstMonthIsWorkedByHand() {
        Prices p = new Prices(110).flat("SPY", 100).flat("AAA", 10)
                .from("AAA", back(FEB28, 2), 11)          // +10% momentum on Feb 28
                .from("AAA", MAR3, 10)                    // bought at 10.00 on Mar 3
                .set("AAA", MAR31, null, 11.0)            // 11.00 at the end of March
                .from("AAA", LocalDate.of(2025, 4, 1), 12);

        BookReport r = MomentumBacktest.runBook(p.stocks("AAA"), p.bars("SPY", null), "SPY", SMALL, KEEP_ALL);

        // 100 − 0.10 cost → 9.99 shares at 10.00; 11.00 on Mar 31 → 109.89
        assertThat(firstMonth(r, MomentumBacktest.BOOK)).isCloseTo(9.89, within(1e-9));
        assertThat(version(r, MomentumBacktest.BOOK).version().curve().get(0).date()).isEqualTo(FEB28);
        assertThat(r.from()).isEqualTo(FEB28);
        assertThat(r.to()).isEqualTo(MAY30);
        assertThat(r.months()).isEqualTo(3);           // March, April, May
        assertThat(r.rebalances()).isEqualTo(1);       // Feb 28 only; May 30 ends the test
        assertThat(version(r, MomentumBacktest.BOOK).rebalances()).isEqualTo(1);
        assertThat(version(r, MomentumBacktest.NO_FILTER).rebalances()).isEqualTo(3);
        // April: no trade for the book version, so no cost: 9.99 × 12.00 / 109.89 − 1
        List<MomentumBacktest.Point> c = version(r, MomentumBacktest.BOOK).version().curve();
        assertThat((c.get(2).value() / c.get(1).value() - 1) * 100).isCloseTo((12.0 / 11.0 - 1) * 100,
                within(1e-9));
    }

    @Test
    void fiveVersionsAreComparedOverTheSameDatesAndTheVersionsTriedAreCounted() {
        Prices p = new Prices(300).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10);

        BookReport r = MomentumBacktest.runBook(p.stocks("AAA", "BBB"), p.bars("SPY", null), "SPY", SMALL,
                KEEP_ALL);

        assertThat(r.versions()).extracting(v -> v.version().name()).containsExactly(MomentumBacktest.BOOK,
                MomentumBacktest.BOOK_NO_SMOOTH, MomentumBacktest.NO_FILTER, MomentumBacktest.EQUAL_WEIGHT, "SPY");
        assertThat(r.versions()).allSatisfy(v -> {
            assertThat(v.version().curve().get(0).date()).isEqualTo(FEB28);
            assertThat(v.version().all().months()).isEqualTo(r.months());
        });
        assertThat(r.versionsTried()).isEqualTo(4);
        assertThat(r.notes()).anyMatch(n -> n.startsWith("Versions tried on this data so far: 4"));
        assertThat(r.notes()).anyMatch(n -> n.contains("not the largest companies by market value"));
        assertThat(r.verdicts()).extracting(MomentumBacktest.Comparison::against)
                .containsExactly("SPY", MomentumBacktest.NO_FILTER);
        assertThat(r.verdicts()).allSatisfy(v -> assertThat(v.verdict()).isEqualTo(MomentumBacktest.TOO_EARLY));
        assertThat(r.notes().get(0)).startsWith("Too early to tell");
    }

    @Test
    void whenNoStockIsLeftTheBookVersionHoldsCashAndSaysSo() {
        Prices p = new Prices(110).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10)
                .from("AAA", back(FEB28, 2), 9).from("BBB", back(FEB28, 2), 9)   // both negative on Feb 28
                .from("AAA", MAR3, 12);

        BookReport r = MomentumBacktest.runBook(p.stocks("AAA", "BBB"), p.bars("SPY", null), "SPY", SMALL,
                KEEP_ALL);

        assertThat(firstMonth(r, MomentumBacktest.BOOK)).isZero();
        assertThat(version(r, MomentumBacktest.BOOK).version().all().pctTimeInCash()).isEqualTo(100.0);
        assertThat(r.rebalancesWithNoStocks()).isEqualTo(1);
        assertThat(r.notes()).anyMatch(n -> n.contains("left no stock"));
    }

    @Test
    void tooLittleHistoryIsTooEarlyToTell() {
        Prices p = new Prices(60).flat("SPY", 100).flat("AAA", 10);   // one February ranking day, no second

        BookReport r = MomentumBacktest.runBook(p.stocks("AAA"), p.bars("SPY", null), "SPY", SMALL, KEEP_ALL);

        assertThat(r.versions()).isEmpty();
        assertThat(r.months()).isZero();
        assertThat(r.notes().get(0)).startsWith("Not enough price history");
        assertThat(r.versionsTried()).isEqualTo(4);
    }

    @Test
    void latestBookRankingListsEveryEligibleStockWithItsBetaSmoothnessAndReason() {
        String[] names = {"AAA", "BBB"};
        Prices p = betaFamily(30, names, new double[]{1.0, 2.0});
        Map<String, List<PriceBar>> stocks = new LinkedHashMap<>(p.stocks(names));

        BookRanking k = MomentumBacktest.latestBook(stocks, p.bars("SPY", null), SMALL,
                new BookRules(6, 0, 100, 0.5, QUARTERS));

        assertThat(k.date()).isEqualTo(sessions(30).get(29));
        assertThat(k.held().size() + k.removed().size()).isEqualTo(2);
        assertThat(k.held()).allSatisfy(c -> {
            assertThat(c.beta()).isNotNull();
            assertThat(c.smoothness()).isNotNull();
            assertThat(c.removedBy()).isNull();
        });
        assertThat(k.removed()).allSatisfy(c -> assertThat(c.removedBy()).isNotNull());
    }
}
