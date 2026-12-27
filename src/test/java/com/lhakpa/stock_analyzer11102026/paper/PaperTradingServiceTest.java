package com.lhakpa.stock_analyzer11102026.paper;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.testsupport.TestSeries;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class PaperTradingServiceTest {

    PriceBarStore bars;
    PaperPositionStore positions;
    PaperTradingService service;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:paper-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        bars = new PriceBarStore(new JdbcTemplate(ds));
        positions = new PaperPositionStore(new JdbcTemplate(ds));
        service = new PaperTradingService(positions, bars, new ScoringProperties());
    }

    static List<PriceBar> series(double... closes) {
        List<PriceBar> out = new ArrayList<>();
        LocalDate d = TestSeries.START;
        for (double c : closes) {
            out.add(new PriceBar(d, c, c + 0.5, c - 0.5, c, 1_000_000));
            d = TestSeries.nextWeekday(d);
        }
        return out;
    }

    void put(String symbol, List<PriceBar> b) {
        bars.insert(symbol, b, "test", "iex", Instant.EPOCH);
    }

    void append(String symbol, double o, double h, double l, double c) {
        List<PriceBar> existing = bars.load(symbol, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        LocalDate last = existing.get(existing.size() - 1).date();
        bars.insert(symbol, List.of(new PriceBar(TestSeries.nextWeekday(last), o, h, l, c, 1_000_000)),
                "test", "iex", Instant.EPOCH);
    }

    @Test
    void openFillsAtLatestStoredCloseWithAtrStop() {
        put("AAA", series(100, 100, 100, 100, 100)); // TR = 1.0 → stop = 100 - 2*1 = 98

        PaperPosition p = service.open("AAA", 10);

        assertThat(p.status()).isEqualTo("OPEN");
        assertThat(p.entryPrice()).isCloseTo(100, within(1e-9));
        assertThat(p.stopPrice()).isCloseTo(98, within(0.01));
        assertThat(p.entryDate()).isEqualTo(TestSeries.START.plusDays(4)); // 5 weekday bars
        assertThat(p.source()).isEqualTo("MANUAL");
    }

    @Test
    void openWithoutBarsIsRejected() {
        assertThatThrownBy(() -> service.open("NOPE", 10))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("NOPE");
    }

    @Test
    void openRejectsZeroNegativeOrNonFiniteShares() {
        put("AAA", series(100, 100, 100));
        for (double bad : new double[]{0, -5, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThatThrownBy(() -> service.open("AAA", bad))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shares");
        }
        assertThat(service.list()).isEmpty();
    }

    @Test
    void refreshClosesStoppedPositionAtTheBreachDate() {
        put("AAA", series(100, 100));        // entry at 100, ATR 1.0 → stop 98
        service.open("AAA", 10);
        append("AAA", 100.5, 100.6, 98.6, 100);  // low 98.6 > stop; close 100 holds (sma = 100)
        append("AAA", 95.5, 95.6, 94.5, 95);     // low 94.5 < stop → gap fill at open 95.5

        int closed = service.refresh();

        assertThat(closed).isEqualTo(1);
        PaperPosition after = service.list().get(0);
        assertThat(after.status()).isEqualTo("CLOSED");
        assertThat(after.exitReason()).isEqualTo("STOP");
        assertThat(after.exitDate()).isEqualTo(TestSeries.nextWeekday(TestSeries.nextWeekday(
                TestSeries.nextWeekday(TestSeries.START))));
        assertThat(after.exitPrice()).isCloseTo(95.5, within(1e-9));
        assertThat(after.exitPrice()).isLessThanOrEqualTo(98);
    }

    @Test
    void refreshClosesOnSma50Break() {
        List<PriceBar> b = new ArrayList<>(series(100));
        for (int i = 0; i < 40; i++) {
            double c = 108;
            b.add(new PriceBar(TestSeries.nextWeekday(b.get(b.size() - 1).date()), c, c + 0.5, c - 0.5, c, 1_000_000));
        }
        put("AAA", b);                          // entry at 108, stop ≈ 106.4
        service.open("AAA", 10);
        append("AAA", 107.5, 108, 106.6, 107);  // close 107 < SMA50 (~107.8); low 106.6 > stop

        int closed = service.refresh();

        assertThat(closed).isEqualTo(1);
        PaperPosition after = service.list().get(0);
        assertThat(after.exitReason()).isEqualTo("SMA50_EXIT");
        assertThat(after.exitPrice()).isCloseTo(107, within(1e-9));
    }

    @Test
    void refreshLeavesHealthyPositionOpenWithMark() {
        put("AAA", series(100));
        service.open("AAA", 10);                // entry 100, stop = 8% cap = 92
        append("AAA", 100.5, 100.6, 99.6, 100);
        append("AAA", 101.5, 101.6, 100.6, 101);
        append("AAA", 103.5, 103.6, 102.6, 103);

        assertThat(service.refresh()).isZero();
        PaperPosition p = service.list().get(0);
        assertThat(p.status()).isEqualTo("OPEN");
        assertThat(p.markPrice()).isCloseTo(103, within(1e-9));
        assertThat(p.unrealizedPnl()).isCloseTo(30, within(1e-9));
    }

    @Test
    void manualCloseUsesLatestClose() {
        put("AAA", series(100));
        PaperPosition p = service.open("AAA", 10);
        append("AAA", 104.5, 104.6, 103.6, 104);

        PaperPosition closed = service.close(p.id());

        assertThat(closed.status()).isEqualTo("CLOSED");
        assertThat(closed.exitReason()).isEqualTo("MANUAL");
        assertThat(closed.exitPrice()).isCloseTo(104, within(1e-9));
        assertThat(closed.realizedPnl()).isCloseTo(40, within(1e-9));
    }

    /** A provider re-adjusting the whole history, as after a split or dividend: every stored price × factor. */
    void readjust(String symbol, double factor) {
        List<PriceBar> all = bars.load(symbol, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        bars.deleteSymbol(symbol);
        bars.insert(symbol, all.stream().map(b -> new PriceBar(b.date(), b.open() * factor, b.high() * factor,
                b.low() * factor, b.close() * factor, Math.round(b.volume() / factor))).toList(),
                "test", "iex", Instant.EPOCH);
    }

    @Test
    void tenForOneSplitIsNotALossAndDoesNotTriggerTheStop() {
        put("AAA", series(100, 100));          // entry 100, stop 98
        service.open("AAA", 10);
        append("AAA", 100.5, 100.6, 99.6, 100);
        readjust("AAA", 0.1);                  // 10-for-1: stored bars now ~10

        assertThat(service.refresh()).isZero();
        PaperPosition p = service.list().get(0);
        assertThat(p.status()).isEqualTo("OPEN");
        assertThat(p.markPrice()).isCloseTo(100, within(1e-6));
        assertThat(p.unrealizedPnl()).isCloseTo(0, within(1e-6));
        assertThat(p.problem()).isNull();
    }

    @Test
    void reverseSplitKeepsTheMarkInTheLedgersPriceTerms() {
        put("AAA", series(100, 100));
        service.open("AAA", 10);
        append("AAA", 101.5, 101.6, 100.6, 101);
        readjust("AAA", 10);                   // 1-for-10: stored bars now ~1010

        assertThat(service.refresh()).isZero();
        PaperPosition p = service.list().get(0);
        assertThat(p.markPrice()).isCloseTo(101, within(1e-6));
        assertThat(p.unrealizedPnl()).isCloseTo(10, within(1e-6));
    }

    @Test
    void smallDividendAdjustmentDoesNotTriggerAFalseStop() {
        put("AAA", series(100, 100));          // entry 100, stop 98
        service.open("AAA", 10);
        readjust("AAA", 0.99);                 // dividend: history scaled down 1%
        append("AAA", 98.5, 99.6, 97.5, 99.5); // low 97.5 adjusted = 98.48 in entry terms, above the stop

        assertThat(service.refresh()).isZero();
        PaperPosition p = service.list().get(0);
        assertThat(p.status()).isEqualTo("OPEN");
        assertThat(p.markPrice()).isCloseTo(99.5 / 0.99, within(1e-6));
    }

    @Test
    void realStopHitAfterASplitClosesAtThePriceInLedgerTerms() {
        put("AAA", series(100, 100));          // entry 100, stop 98
        service.open("AAA", 10);
        readjust("AAA", 0.1);
        append("AAA", 9.55, 9.56, 9.45, 9.5);  // = open 95.5, low 94.5 before the split → stop

        assertThat(service.refresh()).isEqualTo(1);
        PaperPosition p = service.list().get(0);
        assertThat(p.exitReason()).isEqualTo("STOP");
        assertThat(p.exitPrice()).isCloseTo(95.5, within(1e-6));
        assertThat(p.realizedPnl()).isCloseTo(-45, within(1e-6));
    }

    @Test
    void positionClosedBeforeALaterSplitKeepsItsResult() {
        put("AAA", series(100));
        PaperPosition p = service.open("AAA", 10);
        append("AAA", 104.5, 104.6, 103.6, 104);
        service.close(p.id());
        readjust("AAA", 0.1);

        PaperPosition after = service.list().get(0);
        assertThat(after.exitPrice()).isCloseTo(104, within(1e-6));
        assertThat(after.realizedPnl()).isCloseTo(40, within(1e-6));
    }

    @Test
    void manualCloseAfterASplitUsesTheLatestCloseInLedgerTerms() {
        put("AAA", series(100));
        PaperPosition p = service.open("AAA", 10);
        append("AAA", 104.5, 104.6, 103.6, 104);
        readjust("AAA", 0.1);

        PaperPosition closed = service.close(p.id());

        assertThat(closed.exitPrice()).isCloseTo(104, within(1e-6));
        assertThat(closed.realizedPnl()).isCloseTo(40, within(1e-6));
    }

    @Test
    void closeWithNoRecentBarIsAClearErrorNotAFalseZeroResult() {
        put("AAA", series(100, 100));
        PaperPosition p = service.open("AAA", 10);
        List<PriceBar> later = new ArrayList<>();
        LocalDate d = TestSeries.START.plusDays(60);
        for (int i = 0; i < 3; i++) {
            later.add(new PriceBar(d, 50, 51, 49, 50, 1_000));
            d = TestSeries.nextWeekday(d);
        }
        put("BBB", later);                      // the store's latest day is now weeks after AAA's last bar

        assertThatThrownBy(() -> service.close(p.id()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("AAA")
                .hasMessageContaining("no stored price");
        assertThat(service.list()).filteredOn(x -> x.symbol().equals("AAA"))
                .extracting(PaperPosition::status).containsExactly("OPEN");
    }

    @Test
    void missingEntryDateBarLeavesThePositionOpenAndReportsIt() {
        put("AAA", series(100, 100));
        PaperPosition p = service.open("AAA", 10);
        append("AAA", 90.5, 90.6, 80, 90);       // would be a stop hit
        List<PriceBar> all = bars.load("AAA", LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        bars.deleteSymbol("AAA");
        put("AAA", all.stream().filter(b -> !b.date().equals(p.entryDate())).toList());

        assertThat(service.refresh()).isZero();
        PaperPosition after = service.list().get(0);
        assertThat(after.status()).isEqualTo("OPEN");
        assertThat(after.markPrice()).isNull();
        assertThat(after.problem()).contains("No stored bar on the entry date " + p.entryDate());
        assertThatThrownBy(() -> service.close(p.id())).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("entry date");
    }

    @Test
    void aPositionClosesOnlyOnceEvenWhenTwoRefreshesOverlap() throws Exception {
        put("AAA", series(100, 100));           // entry 100, stop 98
        service.open("AAA", 10);
        append("AAA", 95.5, 95.6, 94.5, 95);    // stop hit
        int threads = 8;
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        List<java.util.concurrent.Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> { go.await(); return service.refresh(); }));
        }
        go.countDown();
        int total = 0;
        for (var f : results) {
            total += f.get();
        }
        pool.shutdown();

        assertThat(total).isEqualTo(1);
        assertThat(service.list()).singleElement().extracting(PaperPosition::exitReason).isEqualTo("STOP");
    }

    @Test
    void storeClosesAnOpenPositionOnlyOnce() {
        put("AAA", series(100));
        PaperPosition p = service.open("AAA", 10);

        assertThat(positions.close(p.id(), TestSeries.START, 95, "STOP")).isTrue();
        assertThat(positions.close(p.id(), TestSeries.START, 120, "MANUAL")).isFalse();
        PaperPosition after = positions.find(p.id()).orElseThrow();
        assertThat(after.exitPrice()).isEqualTo(95);
        assertThat(after.exitReason()).isEqualTo("STOP");
    }

    @Test
    void manualCloseAfterAnAutomaticExitKeepsTheAutomaticResult() {
        put("AAA", series(100, 100));
        PaperPosition p = service.open("AAA", 10);
        append("AAA", 95.5, 95.6, 94.5, 95);
        service.refresh();

        PaperPosition again = service.close(p.id());

        assertThat(again.exitReason()).isEqualTo("STOP");
        assertThat(again.exitPrice()).isCloseTo(95.5, within(1e-9));
    }
}
