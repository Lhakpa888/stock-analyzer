package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Kind;
import com.lhakpa.stock_analyzer11102026.trading.TradingService.ReviewRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** The real service, HTTP client and database code against the fake Alpaca server. */
abstract class TradingTestBase {

    /** A clock the test can move. */
    static class TestClock extends Clock {
        Instant now = Instant.parse("2026-12-29T15:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    final TestClock clock = new TestClock();
    final TradingProperties settings = new TradingProperties();
    FakeAlpaca alpaca;
    TradeOrderStore store;
    TradingService service;

    @BeforeEach
    void startFakeAlpaca() throws Exception {
        alpaca = new FakeAlpaca();
        alpaca.lastPrices.put("F", "12.50");
        alpaca.lastPrices.put("T", "24.40");
        store = new TradeOrderStore(TradeOrderStoreTest.freshDatabase());
        service = service(null);
    }

    TradingService service(String offReason) {
        return new TradingService(offReason, settings, AlpacaTradingClientTest.clientFor(alpaca), store, clock,
                Duration.ofMillis(2));
    }

    @AfterEach
    void stopFakeAlpaca() {
        alpaca.close();
    }

    static BigDecimal usd(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    TradingService.Review reviewBuy(String symbol, String shares, String limit, String stop) {
        return service.review(new ReviewRequest(Kind.BUY, symbol, usd(shares), usd(limit), usd(stop)));
    }

    TradingService.Review reviewSell(String symbol, String shares) {
        return service.review(new ReviewRequest(Kind.SELL, symbol, usd(shares), null, null));
    }

    TradingService.Review reviewStop(String symbol, String stop) {
        return service.review(new ReviewRequest(Kind.STOP, symbol, null, null, usd(stop)));
    }

    TradeOrder buy(String symbol, String shares, String limit, String stop) {
        return service.submit(reviewBuy(symbol, shares, limit, stop).id());
    }

    TradeOrder sell(String symbol, String shares) {
        return service.submit(reviewSell(symbol, shares).id());
    }
}
