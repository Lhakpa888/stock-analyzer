package com.lhakpa.stock_analyzer11102026.watchlist;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WatchlistStoreTest {

    static final Instant NOW = Instant.parse("2026-11-30T22:00:00Z");
    static final LocalDate DAY = LocalDate.of(2026, 11, 30);

    WatchlistStore store;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:wl-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        store = new WatchlistStore(new JdbcTemplate(ds));
    }

    @Test
    void insertFindListDelete() {
        WatchlistItem item = store.insert("AAPL", 340.5, NOW);
        assertThat(item.id()).isPositive();
        assertThat(store.find("AAPL")).hasValueSatisfying(i -> {
            assertThat(i.stopLevel()).isEqualTo(340.5);
            assertThat(i.lastState()).isNull();
            assertThat(i.lastBreakout()).isFalse();
        });
        store.insert("MSFT", null, NOW);
        assertThat(store.list()).extracting(WatchlistItem::symbol).containsExactly("AAPL", "MSFT");
        assertThat(store.find("MSFT").orElseThrow().stopLevel()).isNull();

        assertThat(store.delete("AAPL")).isTrue();
        assertThat(store.delete("AAPL")).isFalse();
        assertThat(store.find("AAPL")).isEmpty();
    }

    @Test
    void duplicateSymbolIsRejectedByTheDatabase() {
        store.insert("AAPL", null, NOW);
        assertThatThrownBy(() -> store.insert("AAPL", null, NOW)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void recordCheckAndErrorUpdateTheItem() {
        long id = store.insert("AAPL", 340.0, NOW).id();
        store.recordCheck(id, "WATCHLIST", true, DAY, 355.2, 351.0, DAY, NOW);
        WatchlistItem i = store.find("AAPL").orElseThrow();
        assertThat(i.lastState()).isEqualTo("WATCHLIST");
        assertThat(i.lastBreakout()).isTrue();
        assertThat(i.lastCheckedDate()).isEqualTo(DAY);
        assertThat(i.lastClose()).isEqualTo(355.2);
        assertThat(i.lastEntry()).isEqualTo(351.0);
        assertThat(i.stopHitOn()).isEqualTo(DAY);
        assertThat(i.lastError()).isNull();

        store.recordError(id, "provider down", NOW);
        assertThat(store.find("AAPL").orElseThrow().lastError()).isEqualTo("provider down");
        assertThat(store.find("AAPL").orElseThrow().lastState()).isEqualTo("WATCHLIST");
    }

    @Test
    void alertIsStoredOncePerSymbolTypeAndDay() {
        assertThat(store.addAlert("AAPL", "BREAKOUT", DAY, "broke out", NOW)).isTrue();
        assertThat(store.addAlert("AAPL", "BREAKOUT", DAY, "broke out again", NOW)).isFalse();
        assertThat(store.addAlert("AAPL", "STOP_HIT", DAY, "stopped", NOW)).isTrue();
        assertThat(store.addAlert("AAPL", "BREAKOUT", DAY.plusDays(1), "next day", NOW)).isTrue();
        assertThat(store.alerts(false)).hasSize(3);
    }

    @Test
    void alertsNewestFirstAndReadTracking() {
        store.addAlert("AAPL", "BREAKOUT", DAY, "a", NOW);
        store.addAlert("MSFT", "STOP_HIT", DAY, "b", NOW.plusSeconds(5));
        assertThat(store.alerts(false)).extracting(WatchlistAlert::symbol).containsExactly("MSFT", "AAPL");

        long first = store.alerts(false).get(1).id();
        assertThat(store.markRead(first, NOW)).isTrue();
        assertThat(store.markRead(9999, NOW)).isFalse();
        assertThat(store.alerts(true)).extracting(WatchlistAlert::symbol).containsExactly("MSFT");

        assertThat(store.markAllRead(NOW)).isEqualTo(1);
        assertThat(store.alerts(true)).isEmpty();
        assertThat(store.alerts(false)).allSatisfy(a -> assertThat(a.readAt()).isNotNull());
    }
}
