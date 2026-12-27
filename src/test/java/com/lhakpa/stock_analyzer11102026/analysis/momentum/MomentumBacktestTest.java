package com.lhakpa.stock_analyzer11102026.analysis.momentum;

import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.Month;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.Ranking;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.Report;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.Rules;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest.Version;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Task 15A with hand-worked numbers. Small rules keep the arithmetic checkable: momentum = close 2 sessions ago /
 * close 6 sessions ago − 1, top 2, $5 minimum, top 3 by dollar volume over 3 sessions, 5-session market filter,
 * 5 + 5 bps on every dollar traded. The calendar is every weekday from Wednesday 2025-01-01.
 */
class MomentumBacktestTest {

    static final Rules SMALL = new Rules(2, 6, 2, 5.0, 3, 3, 5, 5.0, 5.0, 0.30);

    /** Weekday sessions from 2025-01-01. */
    static List<LocalDate> sessions(int n) {
        List<LocalDate> out = new ArrayList<>();
        LocalDate d = LocalDate.of(2025, 1, 1);
        while (out.size() < n) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                out.add(d);
            }
            d = d.plusDays(1);
        }
        return out;
    }

    static int idx(LocalDate d) {
        return sessions(400).indexOf(d);
    }

    /** Mutable open/close per session for each symbol; volume 1,000,000. */
    static final class Prices {
        final List<LocalDate> cal;
        final Map<String, double[][]> px = new LinkedHashMap<>();

        Prices(int n) {
            cal = sessions(n);
        }

        Prices flat(String s, double price) {
            double[][] v = new double[cal.size()][2];
            for (double[] row : v) {
                row[0] = price;
                row[1] = price;
            }
            px.put(s, v);
            return this;
        }

        Prices set(String s, LocalDate d, Double open, Double close) {
            int i = cal.indexOf(d);
            if (open != null) {
                px.get(s)[i][0] = open;
            }
            if (close != null) {
                px.get(s)[i][1] = close;
            }
            return this;
        }

        /** Same close from session {@code from} on (opens follow). */
        Prices from(String s, LocalDate d, double price) {
            for (int i = cal.indexOf(d); i < cal.size(); i++) {
                px.get(s)[i][0] = price;
                px.get(s)[i][1] = price;
            }
            return this;
        }

        List<PriceBar> bars(String s, LocalDate lastDay) {
            List<PriceBar> out = new ArrayList<>();
            double[][] v = px.get(s);
            for (int i = 0; i < cal.size(); i++) {
                if (lastDay != null && cal.get(i).isAfter(lastDay)) {
                    break;
                }
                out.add(new PriceBar(cal.get(i), v[i][0], Math.max(v[i][0], v[i][1]), Math.min(v[i][0], v[i][1]),
                        v[i][1], 1_000_000));
            }
            return out;
        }

        Map<String, List<PriceBar>> stocks(String... symbols) {
            Map<String, List<PriceBar>> m = new LinkedHashMap<>();
            for (String s : symbols) {
                m.put(s, bars(s, null));
            }
            return m;
        }
    }

    static final LocalDate JAN31 = LocalDate.of(2025, 1, 31);
    static final LocalDate FEB3 = LocalDate.of(2025, 2, 3);
    static final LocalDate FEB28 = LocalDate.of(2025, 2, 28);

    static Version version(Report r, String name) {
        return r.versions().stream().filter(v -> v.name().equals(name)).findFirst().orElseThrow();
    }

    static double firstMonth(Report r, String name) {
        List<MomentumBacktest.Point> c = version(r, name).curve();
        return (c.get(1).value() / c.get(0).value() - 1) * 100;
    }

    Ranking rankOn(Prices p, Map<String, List<PriceBar>> stocks, LocalDate day) {
        MomentumBacktest.Data d = new MomentumBacktest.Data(stocks, p.bars("SPY", null));
        return MomentumBacktest.rank(d, d.calendar.indexOf(day), SMALL);
    }

    @Test
    void ranksOnTheLastSessionOfEachMonthAndTradesAtTheNextOpen() {
        List<LocalDate> cal = sessions(70);
        List<Integer> days = MomentumBacktest.rankDays(cal);

        assertThat(days.stream().map(cal::get).toList())
                .startsWith(JAN31, FEB28, LocalDate.of(2025, 3, 31));
        assertThat(cal.get(days.get(0) + 1)).isEqualTo(FEB3);
    }

    @Test
    void costsComeOffEveryDollarTradedAndTheMonthIsWorkedByHand() {
        Prices p = new Prices(65).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10)
                .set("SPY", FEB28, null, 102.0).set("AAA", FEB28, null, 11.0);

        Report r = MomentumBacktest.run(p.stocks("AAA", "BBB"), p.bars("SPY", null), "SPY", SMALL);

        // 100 → cost 0.10 → 49.95 in each stock at 10.00; AAA ends Feb 28 at 11.00: 54.945 + 49.95 = 104.895
        assertThat(firstMonth(r, MomentumBacktest.NO_FILTER)).isCloseTo(4.895, within(1e-9));
        // SPY: 99.90 at 100.00, ends at 102.00: 101.898
        assertThat(firstMonth(r, "SPY")).isCloseTo(1.898, within(1e-9));
        assertThat(version(r, MomentumBacktest.NO_FILTER).curve().get(0).date()).isEqualTo(JAN31);
        assertThat(version(r, MomentumBacktest.NO_FILTER).curve().get(1).date()).isEqualTo(FEB28);
    }

    @Test
    void momentumSkipsTheMostRecentMonth() {
        LocalDate day = JAN31;
        LocalDate twoAgo = sessions(30).get(idx(day) - 2);
        LocalDate sixAgo = sessions(30).get(idx(day) - 6);
        Prices p = new Prices(30).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10).flat("CCC", 10)
                .from("AAA", sixAgo, 10).from("AAA", twoAgo, 11).set("AAA", day, null, 30.0) // jump after the skip
                .from("BBB", twoAgo, 12)
                .set("CCC", day, null, 25.0);                                                  // only the last days

        Ranking k = rankOn(p, p.stocks("AAA", "BBB", "CCC"), day);

        assertThat(k.top()).extracting(MomentumBacktest.Ranked::symbol).containsExactly("BBB", "AAA", "CCC");
        assertThat(k.top().get(0).momentumPct()).isCloseTo(20.0, within(1e-9));
        assertThat(k.top().get(1).momentumPct()).isCloseTo(10.0, within(1e-9));
        assertThat(k.top().get(2).momentumPct()).isCloseTo(0.0, within(1e-9));
    }

    @Test
    void aRankingUsesNoPricesAfterItsDay() {
        Prices p = new Prices(40).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10)
                .from("BBB", sessions(40).get(idx(JAN31) - 2), 11);
        Ranking before = rankOn(p, p.stocks("AAA", "BBB"), JAN31);

        p.from("AAA", FEB3, 500);   // AAA soars after the ranking day
        Ranking after = rankOn(p, p.stocks("AAA", "BBB"), JAN31);

        assertThat(after.top()).isEqualTo(before.top());
        assertThat(after.top().get(0).symbol()).isEqualTo("BBB");
    }

    @Test
    void tiesGoToTheAlphabeticallyFirstSymbol() {
        Prices p = new Prices(30).flat("SPY", 100).flat("ZZZ", 10).flat("AAA", 10);

        Ranking k = rankOn(p, p.stocks("ZZZ", "AAA"), JAN31);

        assertThat(k.top()).extracting(MomentumBacktest.Ranked::symbol).containsExactly("AAA", "ZZZ");
    }

    @Test
    void stocksUnderFiveDollarsAndOutsideTheLiquidityCutAreNotEligible() {
        Prices p = new Prices(30).flat("SPY", 100).flat("BIG", 50).flat("MID", 30).flat("LOW", 20)
                .flat("TINY", 10).flat("PENNY", 4);

        Ranking k = rankOn(p, p.stocks("BIG", "MID", "LOW", "TINY", "PENNY"), JAN31);

        assertThat(k.eligible()).isEqualTo(3); // PENNY < $5; TINY is 4th by dollar volume
        assertThat(k.top()).extracting(MomentumBacktest.Ranked::symbol).containsExactly("BIG", "LOW", "MID");
    }

    @Test
    void withTooFewStocksItHoldsWhatIsEligibleAndSaysSo() {
        Prices p = new Prices(65).flat("SPY", 100).flat("AAA", 10).set("AAA", FEB28, null, 11.0);

        Report r = MomentumBacktest.run(p.stocks("AAA"), p.bars("SPY", null), "SPY", SMALL);

        // all 100 − 0.10 cost in AAA at 10.00 → 9.99 shares × 11.00 = 109.89
        assertThat(firstMonth(r, MomentumBacktest.NO_FILTER)).isCloseTo(9.89, within(1e-9));
        assertThat(r.monthsWithFewerThanTop()).isGreaterThan(0);
        assertThat(r.notes()).anyMatch(n -> n.contains("fewer than 2 eligible stocks"));
    }

    @Test
    void theMarketFilterHoldsCashForAMonthWhenTheBenchmarkIsBelowItsAverage() {
        Prices p = new Prices(65).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10)
                .set("SPY", JAN31, null, 90.0)          // below its 5-session average on ranking day
                .set("AAA", FEB28, null, 11.0);

        Report r = MomentumBacktest.run(p.stocks("AAA", "BBB"), p.bars("SPY", null), "SPY", SMALL);

        assertThat(firstMonth(r, MomentumBacktest.WITH_FILTER)).isZero();   // cash earns nothing, no trades
        assertThat(firstMonth(r, MomentumBacktest.NO_FILTER)).isCloseTo(4.895, within(1e-9));
        assertThat(version(r, MomentumBacktest.WITH_FILTER).all().pctTimeInCash()).isGreaterThan(0);
    }

    @Test
    void aStockThatStopsTradingIsSoldAtItsLastPriceAndCounted() {
        LocalDate feb14 = LocalDate.of(2025, 2, 14);
        Prices p = new Prices(65).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10).from("AAA", feb14, 12);
        Map<String, List<PriceBar>> stocks = new LinkedHashMap<>();
        stocks.put("AAA", p.bars("AAA", feb14));   // last bar Feb 14 at 12.00
        stocks.put("BBB", p.bars("BBB", null));

        Report r = MomentumBacktest.run(stocks, p.bars("SPY", null), "SPY", SMALL);

        // AAA: 4.995 shares × 12.00 = 59.94, less 10 bps = 59.88006; plus BBB 49.95 → 109.83006
        assertThat(firstMonth(r, MomentumBacktest.NO_FILTER)).isCloseTo(9.83006, within(1e-9));
        assertThat(r.stoppedTrading()).anySatisfy(x -> {
            assertThat(x.symbol()).isEqualTo("AAA");
            assertThat(x.lastBar()).isEqualTo(feb14);
            assertThat(x.soldAt()).isEqualTo(12.0);
        });
    }

    @Test
    void aSplitInAdjustedHistoryIsNotALoss() {
        // A 10-for-1 split mid-February: the provider's adjusted history shows the stock at 10.00 throughout.
        Prices p = new Prices(65).flat("SPY", 100).flat("SPLT", 10).flat("BBB", 10);

        Report r = MomentumBacktest.run(p.stocks("SPLT", "BBB"), p.bars("SPY", null), "SPY", SMALL);

        assertThat(firstMonth(r, MomentumBacktest.NO_FILTER)).isCloseTo(-0.1, within(1e-9)); // only the entry cost
    }

    @Test
    void theFinal30PercentOfMonthsIsHeldOutAndFewMonthsAreTooEarlyToTell() {
        Prices p = new Prices(280).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10);

        Report r = MomentumBacktest.run(p.stocks("AAA", "BBB"), p.bars("SPY", null), "SPY", SMALL);

        // ranking days Jan 31 2025 … Dec 31 2025 → 11 months; the final round(11 × 0.3) = 3 are held out
        assertThat(r.months()).isEqualTo(11);
        assertThat(r.outOfSampleMonths()).isEqualTo(3);
        assertThat(r.inSampleMonths()).isEqualTo(8);
        assertThat(r.outOfSampleFrom()).isEqualTo(LocalDate.of(2025, 10, 31));
        assertThat(version(r, MomentumBacktest.WITH_FILTER).outOfSample().months()).isEqualTo(3);
        assertThat(r.verdict()).isEqualTo(MomentumBacktest.TOO_EARLY);
        assertThat(r.notes().get(0)).startsWith("Too early to tell: the out-of-sample test has 3 months");
        assertThat(r.versions()).extracting(Version::name).containsExactly(MomentumBacktest.WITH_FILTER,
                MomentumBacktest.NO_FILTER, "SPY", MomentumBacktest.EQUAL_WEIGHT);
        assertThat(r.notes()).anyMatch(n -> n.startsWith("Survivor limit"));
    }

    @Test
    void defaultRulesUseCloses21And252SessionsBackAndNeedThatHistory() {
        int n = 300;
        Prices p = new Prices(n).flat("SPY", 100).flat("AAA", 10);
        for (int i = 0; i < n; i++) {
            p.set("AAA", p.cal.get(i), 10.0 + i, 10.0 + i);
        }
        MomentumBacktest.Data d = new MomentumBacktest.Data(p.stocks("AAA"), p.bars("SPY", null));

        Ranking k = MomentumBacktest.rank(d, 290, Rules.DEFAULT);
        assertThat(k.top().get(0).momentumPct()).isCloseTo(((10.0 + 269) / (10.0 + 38) - 1) * 100, within(1e-9));
        assertThat(MomentumBacktest.rank(d, 251, Rules.DEFAULT).top()).isEmpty();

        Prices shortHistory = new Prices(265).flat("SPY", 100).flat("AAA", 10); // one ranking day after 252 sessions
        Report tooShort = MomentumBacktest.run(shortHistory.stocks("AAA"), shortHistory.bars("SPY", null), "SPY",
                Rules.DEFAULT);
        assertThat(tooShort.verdict()).isEqualTo(MomentumBacktest.TOO_EARLY);
        assertThat(tooShort.notes().get(0)).startsWith("Not enough price history");
    }

    @Test
    void monthMetricsAreWorkedByHand() {
        List<Month> ms = List.of(new Month(JAN31, 10, 100, 0.1, false), new Month(FEB28, -10, 0, 0, true));
        List<Month> bench = List.of(new Month(JAN31, 5, 0, 0, false), new Month(FEB28, -5, 0, 0, false));

        MomentumBacktest.Metrics m = MomentumBacktest.metrics(ms, bench, false);

        assertThat(m.months()).isEqualTo(2);
        assertThat(m.worstDropPct()).isCloseTo(-10.0, within(1e-9));          // 1.10 → 0.99
        assertThat(m.yearlyReturnPct()).isCloseTo((Math.pow(0.99, 6) - 1) * 100, within(1e-9));
        assertThat(m.avgMonthlyTurnoverPct()).isEqualTo(50.0);
        assertThat(m.totalCostsPct()).isEqualTo(0.1);
        assertThat(m.pctMonthsAheadOfBenchmark()).isEqualTo(50.0);
        assertThat(m.pctTimeInCash()).isEqualTo(50.0);
        assertThat(m.volatilityPct()).isCloseTo(Math.sqrt(0.02) * Math.sqrt(12) * 100, within(1e-9));
    }

    @Test
    void withEnoughOutOfSampleMonthsTheVerdictAndRangeAreGiven() {
        Prices p = new Prices(2600).flat("SPY", 100).flat("AAA", 10).flat("BBB", 10);

        Report r = MomentumBacktest.run(p.stocks("AAA", "BBB"), p.bars("SPY", null), "SPY", SMALL);

        assertThat(r.outOfSampleMonths()).isGreaterThanOrEqualTo(30);
        assertThat(r.verdict()).isNotEqualTo(MomentumBacktest.TOO_EARLY);
        assertThat(r.oosExcessCi95LoPct()).isNotNull();
        assertThat(r.oosAvgMonthlyExcessPct()).isCloseTo(0.0, within(1e-9)); // flat prices, no trades after month 1
    }
}
