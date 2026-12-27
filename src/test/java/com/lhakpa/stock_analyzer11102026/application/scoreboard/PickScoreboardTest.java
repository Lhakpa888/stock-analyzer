package com.lhakpa.stock_analyzer11102026.application.scoreboard;

import com.lhakpa.stock_analyzer11102026.analysis.validation.StatMethods;
import com.lhakpa.stock_analyzer11102026.application.scoreboard.PickScoreboard.HorizonStats;
import com.lhakpa.stock_analyzer11102026.application.scoreboard.PickScoreboard.Outcome;
import com.lhakpa.stock_analyzer11102026.application.scoreboard.PickScoreboard.Pick;
import com.lhakpa.stock_analyzer11102026.application.scoreboard.PickScoreboard.Report;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Task 13A, with hand-worked numbers. The benchmark calendar is every weekday from Monday 2026-01-05.
 * Entry = open of the first session after the scan date; exit = close of session h (the entry day is session 1).
 */
class PickScoreboardTest {

    static final LocalDate MON = LocalDate.of(2026, 1, 5);

    /** The n-th benchmark session, 1-based: weekdays from Monday 2026-01-05. */
    static LocalDate session(int n) {
        LocalDate d = MON;
        for (int i = 1; i < n; i++) {
            d = d.plusDays(d.getDayOfWeek() == DayOfWeek.FRIDAY ? 3 : 1);
        }
        return d;
    }

    static PriceBar bar(LocalDate d, double open, double close) {
        return new PriceBar(d, open, Math.max(open, close), Math.min(open, close), close, 1_000_000);
    }

    /** Flat bars at {@code price} for sessions 1..n. */
    static List<PriceBar> flat(int n, double price) {
        List<PriceBar> out = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            out.add(bar(session(i), price, price));
        }
        return out;
    }

    /** Copy of {@code bars} with session {@code n}'s open and close set. */
    static List<PriceBar> with(List<PriceBar> bars, int n, Double open, Double close) {
        List<PriceBar> out = new ArrayList<>(bars);
        PriceBar b = out.get(n - 1);
        out.set(n - 1, bar(b.date(), open != null ? open : b.open(), close != null ? close : b.close()));
        return out;
    }

    static Pick pick(String ticker, LocalDate asOf) {
        return pick(ticker, asOf, "WATCHLIST", 65, "FAVORABLE");
    }

    static Pick pick(String ticker, LocalDate asOf, String state, double canSlim, String regime) {
        return new Pick(1, ticker, asOf, state, canSlim, regime, false);
    }

    final Map<String, List<PriceBar>> bars = new HashMap<>();
    List<PriceBar> spy = flat(80, 200);

    Report run(List<Pick> picks) {
        return PickScoreboard.compute(picks, t -> bars.getOrDefault(t, List.of()), spy, "SPY");
    }

    static HorizonStats stats(List<HorizonStats> list, int h) {
        return list.stream().filter(s -> s.horizon() == h).findFirst().orElseThrow();
    }

    static Outcome outcome(Report r, String ticker, LocalDate asOf, int h) {
        return r.picks().stream().filter(p -> p.ticker().equals(ticker) && p.asOf().equals(asOf)).findFirst()
                .orElseThrow().outcomes().stream().filter(o -> o.horizon() == h).findFirst().orElseThrow();
    }

    @Test
    void entersAtTheNextSessionsOpenAndExitsAtTheCloseOfSessionH() {
        // scanned after the close on Friday Jan 2; next session is Monday Jan 5 (session 1)
        bars.put("AAA", with(with(flat(80, 50), 1, 50.0, null), 5, null, 55.0));
        spy = with(with(spy, 1, 200.0, null), 5, null, 202.0);

        Report r = run(List.of(pick("AAA", LocalDate.of(2026, 1, 2))));

        Outcome five = outcome(r, "AAA", LocalDate.of(2026, 1, 2), 5);
        assertThat(five.status()).isEqualTo("SCORED");
        assertThat(five.entryDate()).isEqualTo(session(1)).isEqualTo(LocalDate.of(2026, 1, 5));
        assertThat(five.exitDate()).isEqualTo(session(5)).isEqualTo(LocalDate.of(2026, 1, 9));
        assertThat(five.entryPrice()).isEqualTo(50.0);
        assertThat(five.exitPrice()).isEqualTo(55.0);
        assertThat(five.returnPct()).isCloseTo(10.0, within(1e-9));
        assertThat(five.benchmarkReturnPct()).isCloseTo(1.0, within(1e-9));
        assertThat(five.excessPct()).isCloseTo(9.0, within(1e-9));
        assertThat(outcome(r, "AAA", LocalDate.of(2026, 1, 2), 20).exitDate()).isEqualTo(session(20));
    }

    @Test
    void aScanOnASessionDayEntersTheNextSession() {
        bars.put("AAA", flat(80, 50));

        Outcome o = outcome(run(List.of(pick("AAA", session(3)))), "AAA", session(3), 5);

        assertThat(o.entryDate()).isEqualTo(session(4));
        assertThat(o.exitDate()).isEqualTo(session(8));
    }

    @Test
    void returnsComeFromAdjustedStoredBarsSoALaterTenForOneSplitIsNotALoss() {
        // Before the split the stock traded near $100. After a 10-for-1 split the provider reloads history
        // adjusted, so the stored bars show 10.00 → 10.50. The candidate's saved last price (~100) is not used.
        bars.put("SPLT", with(with(flat(80, 10.5), 1, 10.0, null), 5, null, 10.5));

        Outcome o = outcome(run(List.of(pick("SPLT", LocalDate.of(2026, 1, 2)))), "SPLT", LocalDate.of(2026, 1, 2), 5);

        assertThat(o.entryPrice()).isEqualTo(10.0);
        assertThat(o.returnPct()).isCloseTo(5.0, within(1e-9));
    }

    @Test
    void repeatsOfTheSameStockAreIgnoredUntilItsWindowHasEnded() {
        bars.put("AAA", flat(80, 50));
        LocalDate first = LocalDate.of(2026, 1, 2);       // window sessions 1..5 (5-day), 1..20 (20-day)
        LocalDate again = session(2);                       // entry session 3: inside both windows
        LocalDate later = session(6);                       // entry session 7: after the 5-day window, inside 20

        Report r = run(List.of(pick("AAA", again), pick("AAA", first), pick("AAA", later)));

        assertThat(outcome(r, "AAA", first, 5).status()).isEqualTo("SCORED");
        assertThat(outcome(r, "AAA", again, 5).status()).isEqualTo("REPEAT");
        assertThat(outcome(r, "AAA", later, 5).status()).isEqualTo("SCORED");
        assertThat(outcome(r, "AAA", later, 20).status()).isEqualTo("REPEAT");
        assertThat(stats(r.allPicks(), 5).scored()).isEqualTo(2);
        assertThat(stats(r.allPicks(), 20).scored()).isEqualTo(1);
        assertThat(stats(r.allPicks(), 20).repeats()).isEqualTo(2);
    }

    @Test
    void aWindowThatHasNotFinishedIsPendingNotZero() {
        bars.put("AAA", flat(80, 50));
        spy = flat(30, 200); // 30 sessions so far

        Report r = run(List.of(pick("AAA", session(20))));  // entry session 21

        assertThat(outcome(r, "AAA", session(20), 5).status()).isEqualTo("SCORED");    // exit session 25
        assertThat(outcome(r, "AAA", session(20), 20).status()).isEqualTo("PENDING");  // exit session 40
        assertThat(outcome(r, "AAA", session(20), 20).returnPct()).isNull();
        assertThat(stats(r.allPicks(), 20).pending()).isEqualTo(1);
        assertThat(stats(r.allPicks(), 20).scored()).isZero();

        Report latest = run(List.of(pick("BBB", session(30)))); // scanned on the latest session
        assertThat(outcome(latest, "BBB", session(30), 5).status()).isEqualTo("PENDING");
    }

    @Test
    void missingOrEarlyEndingPricesAreCountedAsMissing() {
        bars.put("GONE", flat(3, 50));          // stops trading after session 3
        // "NONE" has no stored bars at all

        Report r = run(List.of(pick("GONE", LocalDate.of(2026, 1, 2)), pick("NONE", LocalDate.of(2026, 1, 2))));

        assertThat(outcome(r, "GONE", LocalDate.of(2026, 1, 2), 5).status()).isEqualTo("MISSING");
        assertThat(outcome(r, "NONE", LocalDate.of(2026, 1, 2), 5).status()).isEqualTo("MISSING");
        assertThat(stats(r.allPicks(), 5).missing()).isEqualTo(2);
        assertThat(stats(r.allPicks(), 5).scored()).isZero();
    }

    @Test
    void didNotQualifyStocksAreScoredAsTheirOwnGroup() {
        bars.put("AAA", flat(80, 50));
        bars.put("BAD", flat(80, 50));

        Report r = run(List.of(pick("AAA", LocalDate.of(2026, 1, 2)),
                pick("BAD", LocalDate.of(2026, 1, 2), "INVALIDATED", 40, "FAVORABLE"),
                pick("THIN", LocalDate.of(2026, 1, 2), "INSUFFICIENT_DATA", 20, "FAVORABLE")));

        assertThat(stats(r.allPicks(), 5).scored()).isEqualTo(1);
        assertThat(stats(r.didNotQualify(), 5).scored()).isEqualTo(1);
        assertThat(stats(r.didNotQualify(), 5).missing()).isEqualTo(1);
    }

    @Test
    void belowTheMinimumSampleTheCountsAreGivenButTheResultIsTooEarlyToTell() {
        bars.put("AAA", with(flat(80, 50), 5, null, 55.0));

        HorizonStats s = stats(run(List.of(pick("AAA", LocalDate.of(2026, 1, 2)))).allPicks(), 5);

        assertThat(s.scored()).isEqualTo(1).isLessThan(StatMethods.MIN_SAMPLE);
        assertThat(s.verdict()).isEqualTo("TOO_EARLY_TO_TELL");
        assertThat(s.avgReturnPct()).isNull();
        assertThat(s.avgExcessPct()).isNull();
        assertThat(s.excessCi95LoPct()).isNull();
    }

    @Test
    void withEnoughPicksTheAveragesRangeAndVerdictAreReported() {
        // 30 stocks, picked on 3 scan dates (10 each): every one gains 10% while SPY is flat
        List<Pick> picks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            String t = "S" + i;
            LocalDate asOf = session(1 + (i % 3));          // entries at sessions 2, 3 and 4
            int entry = 2 + (i % 3);
            bars.put(t, with(with(flat(80, 55), entry, 50.0, null), entry + 4, null, 55.0 + (i % 2)));
            picks.add(pick(t, asOf));
        }

        HorizonStats s = stats(run(picks).allPicks(), 5);

        assertThat(s.scored()).isEqualTo(30);
        assertThat(s.avgBenchmarkReturnPct()).isCloseTo(0.0, within(1e-9));
        assertThat(s.avgReturnPct()).isCloseTo(11.0, within(1e-9));   // half +10%, half +12%
        assertThat(s.medianReturnPct()).isCloseTo(11.0, within(1e-9));
        assertThat(s.avgExcessPct()).isCloseTo(11.0, within(1e-9));
        assertThat(s.pctBeatBenchmark()).isEqualTo(100.0);
        assertThat(s.excessCi95LoPct()).isGreaterThan(0.0);
        assertThat(s.verdict()).isEqualTo(StatMethods.Evidence.PROMISING_OUT_OF_SAMPLE.name());
    }

    @Test
    void breakdownsGroupPicksByStateScoreBandAndRegime() {
        bars.put("AAA", flat(80, 50));
        bars.put("BBB", flat(80, 50));
        LocalDate d = LocalDate.of(2026, 1, 2);

        Report r = run(List.of(pick("AAA", d, "READY_FOR_REVIEW", 82, "FAVORABLE"),
                pick("BBB", d, "WATCHLIST", 63, "UNCERTAIN")));

        assertThat(r.byState()).extracting(PickScoreboard.Group::name)
                .containsExactly("READY_FOR_REVIEW", "WATCHLIST");
        assertThat(r.byCanSlimBand()).extracting(PickScoreboard.Group::name).containsExactly("80+", "60–69");
        assertThat(r.byRegime()).extracting(PickScoreboard.Group::name).containsExactly("FAVORABLE", "UNCERTAIN");
        assertThat(stats(r.byState().get(0).stats(), 5).scored()).isEqualTo(1);
    }

    @Test
    void noPicksAndNoBenchmarkGiveAnEmptyScoreboard() {
        Report empty = run(List.of());
        assertThat(stats(empty.allPicks(), 5).scored()).isZero();
        assertThat(empty.picks()).isEmpty();

        spy = List.of();
        bars.put("AAA", flat(80, 50));
        Report noBenchmark = run(List.of(pick("AAA", LocalDate.of(2026, 1, 2))));
        assertThat(stats(noBenchmark.allPicks(), 5).pending()).isEqualTo(1);
        assertThat(noBenchmark.notes()).anyMatch(n -> n.contains("SPY"));
    }
}
