package com.lhakpa.stock_analyzer11102026.watchlist;

import com.lhakpa.stock_analyzer11102026.watchlist.WatchlistService.Observation;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Alert rules over a real (H2) store with a scripted observer standing in for the analysis pipeline. */
class WatchlistServiceTest {

    static final LocalDate D1 = LocalDate.of(2026, 11, 24);
    static final LocalDate D2 = D1.plusDays(1);
    static final LocalDate D3 = D1.plusDays(2);

    /** symbol → what the "analysis" reports right now; a null value makes observe() throw. */
    final Map<String, Observation> market = new HashMap<>();
    WatchlistStore store;
    WatchlistService service;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:wls-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        store = new WatchlistStore(new JdbcTemplate(ds));
        WatchlistService.Observer observer = sym -> {
            Observation o = market.get(sym);
            if (o == null) {
                throw new IllegalStateException("provider down for " + sym);
            }
            return o;
        };
        service = new WatchlistService(store, observer,
                Clock.fixed(Instant.parse("2026-11-30T22:00:00Z"), ZoneOffset.UTC));
    }

    static Observation obs(LocalDate d, double close, double low, String state, boolean breakout) {
        return new Observation(d, close, low, state, breakout, 100.0, 92.0);
    }

    @Test
    @DisplayName("adding records the starting state and the stop level, and creates no alerts")
    void addRecordsBaselineWithoutAlerting() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        WatchlistItem item = service.add(" aapl ");

        assertThat(item.symbol()).isEqualTo("AAPL");
        assertThat(item.stopLevel()).isEqualTo(92.0);
        assertThat(item.lastState()).isEqualTo("WATCHLIST");
        assertThat(item.lastCheckedDate()).isEqualTo(D1);
        assertThat(service.alerts(false)).isEmpty();

        assertThat(service.check().alerts()).isZero(); // same data again → still nothing
    }

    @Test
    void addRejectsBlankAndDuplicateSymbols() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");
        assertThatThrownBy(() -> service.add("aapl")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already");
        assertThatThrownBy(() -> service.add("  ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("a Radar state change creates one alert naming both states")
    void stateChangeAlerts() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");

        market.put("AAPL", obs(D2, 99, 98, "APPROACHING_ENTRY", false));
        var summary = service.check();

        assertThat(summary.checked()).isEqualTo(1);
        assertThat(summary.alerts()).isEqualTo(1);
        WatchlistAlert a = service.alerts(true).get(0);
        assertThat(a.type()).isEqualTo("STATE_CHANGE");
        assertThat(a.tradingDate()).isEqualTo(D2);
        assertThat(a.message()).contains("WATCHLIST").contains("APPROACHING_ENTRY");
        assertThat(service.check().alerts()).isZero();
    }

    @Test
    @DisplayName("a breakout alerts on the day it confirms, not again while it persists")
    void breakoutAlertsOnTransitionOnly() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");

        market.put("AAPL", obs(D2, 103, 99, "WATCHLIST", true));
        assertThat(service.check().alerts()).isEqualTo(1);
        assertThat(service.alerts(false).get(0).type()).isEqualTo("BREAKOUT");
        assertThat(service.alerts(false).get(0).message()).contains("103.00").contains("100.00");

        market.put("AAPL", obs(D3, 105, 102, "WATCHLIST", true));
        assertThat(service.check().alerts()).isZero();
    }

    @Test
    @DisplayName("a stop hit alerts once when the daily low touches the saved stop")
    void stopHitAlertsOnce() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");

        market.put("AAPL", obs(D2, 94, 92.0, "WATCHLIST", false)); // low == stop → touched
        assertThat(service.check().alerts()).isEqualTo(1);
        WatchlistAlert a = service.alerts(false).get(0);
        assertThat(a.type()).isEqualTo("STOP_HIT");
        assertThat(a.message()).contains("92.00");
        assertThat(store.find("AAPL").orElseThrow().stopHitOn()).isEqualTo(D2);

        market.put("AAPL", obs(D3, 90, 88, "WATCHLIST", false)); // still below → no repeat
        assertThat(service.check().alerts()).isZero();
    }

    @Test
    void stopLevelIsKeptFromAddTimeNotRecomputed() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");
        market.put("AAPL", new Observation(D2, 120, 118, "WATCHLIST", false, 125.0, 115.0));
        service.check();
        assertThat(store.find("AAPL").orElseThrow().stopLevel()).isEqualTo(92.0);
        assertThat(service.alerts(false)).isEmpty(); // low 118 is far above the saved 92 stop
    }

    @Test
    void stockWithoutAStopLevelNeverGetsStopAlerts() {
        market.put("AAPL", new Observation(D1, 98, 97, "INVALIDATED", false, null, null));
        assertThat(service.add("AAPL").stopLevel()).isNull();

        market.put("AAPL", new Observation(D2, 50, 1, "INVALIDATED", false, null, null));
        assertThat(service.check().alerts()).isZero();
    }

    @Test
    @DisplayName("one failing symbol is recorded and does not stop the others")
    void failingSymbolIsIsolated() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        market.put("MSFT", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");
        service.add("MSFT");

        market.remove("AAPL"); // AAPL now throws
        market.put("MSFT", obs(D2, 103, 99, "READY_FOR_REVIEW", true));
        var summary = service.check();

        assertThat(summary.checked()).isEqualTo(1);
        assertThat(summary.failed()).isEqualTo(1);
        assertThat(summary.alerts()).isEqualTo(2); // MSFT: breakout + state change
        assertThat(store.find("AAPL").orElseThrow().lastError()).contains("provider down");
        assertThat(store.find("MSFT").orElseThrow().lastError()).isNull();
    }

    @Test
    void removeDeletesTheItemAndUnknownSymbolIsRejected() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");
        service.remove("aapl");
        assertThat(service.list()).isEmpty();
        assertThatThrownBy(() -> service.remove("AAPL")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void markReadAndMarkAllRead() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");
        market.put("AAPL", obs(D2, 103, 92, "READY_FOR_REVIEW", true)); // 3 alerts
        service.check();
        assertThat(service.alerts(true)).hasSize(3);

        service.markRead(service.alerts(true).get(0).id());
        assertThat(service.alerts(true)).hasSize(2);
        assertThat(service.markAllRead()).isEqualTo(2);
        assertThat(service.alerts(true)).isEmpty();
        assertThatThrownBy(() -> service.markRead(9999)).isInstanceOf(IllegalArgumentException.class);
    }

    /** What the analysis shows after the provider re-adjusted history: {@code closeOnD1} is D1's close today. */
    static Observation adjusted(LocalDate d, double close, double low, double closeOnD1) {
        return new Observation(d, close, low, "WATCHLIST", false, 100.0, 92.0, Map.of(D1, closeOnD1));
    }

    @Test
    void tenForOneSplitScalesTheSavedStopInsteadOfAlerting() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));   // stop 92 saved, last close 98 on D1
        service.add("AAPL");
        market.put("AAPL", adjusted(D2, 9.9, 9.5, 9.8));            // D1 now reads 9.8: a 10-for-1 split

        assertThat(service.check().alerts()).isZero();
        WatchlistItem item = service.list().get(0);
        assertThat(item.stopLevel()).isCloseTo(9.2, org.assertj.core.api.Assertions.within(1e-9));
        assertThat(item.stopHitOn()).isNull();
    }

    @Test
    void reverseSplitScalesTheStopUp() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");
        market.put("AAPL", adjusted(D2, 990, 975, 980));

        assertThat(service.check().alerts()).isZero();
        assertThat(service.list().get(0).stopLevel()).isCloseTo(920, org.assertj.core.api.Assertions.within(1e-9));
    }

    @Test
    void smallDividendAdjustmentScalesTheStopAndAvoidsAFalseHit() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");
        market.put("AAPL", adjusted(D2, 95, 91.5, 97.02));          // 1% adjustment: stop 92 → 91.08

        assertThat(service.check().alerts()).isZero();
        assertThat(service.list().get(0).stopLevel()).isCloseTo(91.08, org.assertj.core.api.Assertions.within(1e-9));
    }

    @Test
    void realStopHitAfterASplitStillAlertsAtTheScaledStop() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");
        market.put("AAPL", adjusted(D2, 9.9, 9.5, 9.8));
        service.check();
        market.put("AAPL", new Observation(D3, 9.15, 9.1, "WATCHLIST", false, 10.0, 9.0, Map.of(D2, 9.9)));

        assertThat(service.check().alerts()).isEqualTo(1);
        assertThat(service.alerts(false).get(0).message()).isEqualTo("Stop hit: daily low 9.10 touched stop 9.20");
        assertThat(service.list().get(0).stopHitOn()).isEqualTo(D3);
    }

    @Test
    void roundingDifferencesDoNotMoveTheStop() {
        market.put("AAPL", obs(D1, 98, 97, "WATCHLIST", false));
        service.add("AAPL");
        market.put("AAPL", adjusted(D2, 99, 98, 98.004));

        service.check();
        assertThat(service.list().get(0).stopLevel()).isEqualTo(92.0);
    }
}
