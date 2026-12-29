package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Kind;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Status;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class TradeOrderStoreTest {

    static final Instant NOW = Instant.parse("2026-12-29T15:00:00Z");

    TradeOrderStore store;

    static JdbcTemplate freshDatabase() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:trade-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        return new JdbcTemplate(ds);
    }

    @BeforeEach
    void setUp() {
        store = new TradeOrderStore(freshDatabase());
    }

    TradeOrder review(TradingMode mode, Kind kind, String symbol) {
        return store.insert(mode, kind, symbol, 5, new BigDecimal("12.50"), new BigDecimal("11.25"), NOW);
    }

    @Test
    void aReviewIsSavedWithItsOwnUniqueOrderId() {
        TradeOrder a = review(TradingMode.PRACTICE, Kind.BUY, "F");
        TradeOrder b = review(TradingMode.PRACTICE, Kind.BUY, "F");

        assertThat(a.clientOrderId()).isNotBlank().isNotEqualTo(b.clientOrderId());
        assertThat(store.find(a.id())).hasValueSatisfying(o -> {
            assertThat(o.clientOrderId()).isEqualTo(a.clientOrderId());
            assertThat(o.mode()).isEqualTo(TradingMode.PRACTICE);
            assertThat(o.kind()).isEqualTo(Kind.BUY);
            assertThat(o.shares()).isEqualTo(5);
            assertThat(o.price()).isEqualByComparingTo("12.50");
            assertThat(o.stopPrice()).isEqualByComparingTo("11.25");
            assertThat(o.status()).isEqualTo(Status.REVIEWED);
            assertThat(o.createdAt()).isEqualTo(NOW);
        });
        assertThat(store.find(999)).isEmpty();
    }

    @Test
    void onlyOneOfManySimultaneousClicksCanClaimAReview() throws Exception {
        long id = review(TradingMode.PRACTICE, Kind.BUY, "F").id();
        try (var pool = Executors.newFixedThreadPool(8)) {
            var tries = IntStream.range(0, 24).<Callable<Boolean>>mapToObj(i -> () -> store.claim(id, NOW)).toList();
            long won = 0;
            for (var f : pool.invokeAll(tries)) {
                won += f.get() ? 1 : 0;
            }
            assertThat(won).isEqualTo(1);
        }
    }

    @Test
    void unresolvedOrdersAreSeparatePerMode() {
        TradeOrder practice = review(TradingMode.PRACTICE, Kind.BUY, "F");
        TradeOrder real = review(TradingMode.REAL, Kind.BUY, "F");
        store.finish(practice.id(), Status.UNKNOWN, null, "no answer", NOW);
        store.finish(real.id(), Status.ACCEPTED, "alp-1", null, NOW);

        assertThat(store.unresolved(TradingMode.PRACTICE, 0)).extracting(TradeOrder::id).containsExactly(practice.id());
        assertThat(store.unresolved(TradingMode.REAL, 0)).isEmpty();
        assertThat(store.find(real.id()).orElseThrow().alpacaOrderId()).isEqualTo("alp-1");
    }

    @Test
    void anOrderCutOffByARestartBecomesUnknown() {
        TradeOrder cutOff = review(TradingMode.PRACTICE, Kind.SELL, "F");
        TradeOrder waiting = review(TradingMode.PRACTICE, Kind.BUY, "T");
        store.claim(cutOff.id(), NOW);

        store.markInterrupted(NOW);

        assertThat(store.find(cutOff.id()).orElseThrow().status()).isEqualTo(Status.UNKNOWN);
        assertThat(store.find(cutOff.id()).orElseThrow().message()).contains("closed");
        assertThat(store.find(waiting.id()).orElseThrow().status()).isEqualTo(Status.REVIEWED);
    }

    @Test
    void problemsListsWhatWasNotPlacedNewestFirst() {
        TradeOrder rejected = review(TradingMode.PRACTICE, Kind.BUY, "F");
        TradeOrder accepted = review(TradingMode.PRACTICE, Kind.BUY, "T");
        TradeOrder notSent = review(TradingMode.PRACTICE, Kind.SELL, "T");
        review(TradingMode.PRACTICE, Kind.BUY, "KO"); // only reviewed: nothing to report
        store.finish(rejected.id(), Status.REJECTED, null, "insufficient buying power", NOW);
        store.finish(accepted.id(), Status.ACCEPTED, "alp-1", null, NOW);
        store.finish(notSent.id(), Status.NOT_SENT, null, "market closed", NOW);

        assertThat(store.problems(TradingMode.PRACTICE)).extracting(TradeOrder::id)
                .containsExactly(notSent.id(), rejected.id());
    }

    @Test
    void problemsNeverDropsAnUnresolvedOrderBehindNewerRefusals() {
        TradeOrder unknown = review(TradingMode.PRACTICE, Kind.SELL, "F");
        store.finish(unknown.id(), Status.UNKNOWN, null, "no answer", NOW);
        for (int i = 0; i < 25; i++) {
            store.finish(review(TradingMode.PRACTICE, Kind.BUY, "T").id(), Status.REJECTED, null, "no", NOW);
        }
        // it blocks other sells until "Check again" is clicked, so that button must stay on the page
        assertThat(store.problems(TradingMode.PRACTICE)).hasSize(20).first()
                .extracting(TradeOrder::id).isEqualTo(unknown.id());
    }

    @Test
    void aVeryLongReasonIsCutToFit() {
        TradeOrder o = review(TradingMode.PRACTICE, Kind.BUY, "F");
        store.finish(o.id(), Status.REJECTED, null, "x".repeat(5000), NOW);
        assertThat(store.find(o.id()).orElseThrow().message()).hasSize(1000);
    }
}
