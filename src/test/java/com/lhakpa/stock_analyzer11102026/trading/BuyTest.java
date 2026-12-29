package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.trading.FakeAlpaca.Fault;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Status;
import com.lhakpa.stock_analyzer11102026.trading.TradingService.TradeRefusedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BuyTest extends TradingTestBase {

    // ── review ───────────────────────────────────────────────────────────────

    @Test
    void reviewShowsWhatTheOrderCostsAndCanLoseAndSendsNothing() {
        TradingService.Review r = reviewBuy("f", "10", "12.60", "11.25");

        assertThat(r.mode()).isEqualTo(TradingMode.PRACTICE);
        assertThat(r.symbol()).isEqualTo("F");
        assertThat(r.shares()).isEqualTo(10);
        assertThat(r.price()).isEqualByComparingTo("12.60");
        assertThat(r.total()).isEqualByComparingTo("126.00");
        assertThat(r.stopPrice()).isEqualByComparingTo("11.25");
        assertThat(r.estimatedLoss()).isEqualByComparingTo("13.50");
        assertThat(r.quote().price()).isEqualByComparingTo("12.50");
        assertThat(r.quote().time()).isEqualTo(Instant.parse("2026-12-29T14:59:30Z"));
        assertThat(r.quote().feed()).isEqualTo("iex");
        assertThat(r.expiresOn()).isEqualTo(LocalDate.of(2027, 3, 29));
        assertThat(alpaca.orderPosts).isEmpty();
    }

    @Test
    void warnsAboutAnOldPrice() {
        assertThat(reviewBuy("F", "1", "12.50", "11").warnings()).noneMatch(w -> w.contains("minutes old"));
        alpaca.tradeTime = Instant.parse("2026-12-29T14:40:00Z");
        assertThat(reviewBuy("F", "1", "12.50", "11").warnings()).anyMatch(w -> w.contains("20 minutes old"));
    }

    @Test
    void warnsWhenALimitAboveTheLastPriceWouldFillRightAway() {
        assertThat(reviewBuy("F", "1", "13.40", "12").warnings()).anyMatch(w -> w.contains("above the last price"));
        assertThat(reviewBuy("F", "1", "12.40", "12").warnings()).noneMatch(w -> w.contains("above the last price"));
    }

    @Test
    void warnsWhenTheStopIsNotBelowTheLastPrice() {
        assertThat(reviewBuy("F", "1", "13.40", "12.80").warnings()).anyMatch(w -> w.contains("stop is not below"));
    }

    @Test
    void warnsThatABuyPlacedWhileTheMarketIsClosedWaits() {
        alpaca.marketOpen = false;
        assertThat(reviewBuy("F", "1", "12.40", "12").warnings()).anyMatch(w -> w.contains("market is closed"));
    }

    @Test
    void warnsAboutAnotherOpenBuyOfTheSameStock() {
        buy("F", "3", "12.00", "11");
        assertThat(reviewBuy("F", "1", "12.00", "11").warnings()).anyMatch(w -> w.contains("already have an open buy"));
    }

    // ── limits ───────────────────────────────────────────────────────────────

    @ParameterizedTest
    @ValueSource(strings = {"1.5", "0", "-1", "0.001"})
    void onlyWholeShares(String shares) {
        assertThatThrownBy(() -> reviewBuy("F", shares, "12", "11")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("whole number of shares");
    }

    @Test
    void sharesAreRequired() {
        assertThatThrownBy(() -> reviewBuy("F", null, "12", "11")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theDollarCapIncludesTheLimitAndIsInclusive() {
        assertThat(reviewBuy("F", "80", "12.50", "11").total()).isEqualByComparingTo("1000");
        assertThatThrownBy(() -> reviewBuy("F", "81", "12.50", "11")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("MAX_ORDER_USD").hasMessageContaining("$1000");
    }

    @Test
    void aBuyUsesCashNotMargin() {
        alpaca.cash = "100";
        alpaca.nonMarginableBuyingPower = "100"; // the fake account still reports 400000 of margin buying power
        assertThatThrownBy(() -> reviewBuy("F", "10", "12.50", "11")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("$100.00").hasMessageContaining("cash");
        assertThat(reviewBuy("F", "8", "12.50", "11").total()).isEqualByComparingTo("100");
    }

    @Test
    void cashSetAsideForOpenBuysCannotBeSpentTwice() {
        alpaca.cash = "300";
        buy("T", "10", "20", "18"); // reserves 200
        assertThatThrownBy(() -> reviewBuy("F", "10", "12.50", "11")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("$100.00");
    }

    @Test
    void onlyTheUnfilledPartOfAnOpenBuyIsSetAside() {
        alpaca.cash = "300";
        buy("T", "10", "20", "18");
        alpaca.fillBuy(alpaca.only("T", "buy"), 5); // 5 left at 20
        assertThat(reviewBuy("F", "16", "12.50", "11").total()).isEqualByComparingTo("200");
        assertThatThrownBy(() -> reviewBuy("F", "17", "12.50", "11")).isInstanceOf(TradeRefusedException.class);
    }

    @Test
    void cashIsCheckedAgainWhenTheOrderIsPlaced() {
        long id = reviewBuy("F", "10", "12.50", "11").id();
        alpaca.cash = "50";

        TradeOrder o = service.submit(id);

        assertThat(o.status()).isEqualTo(Status.NOT_SENT);
        assertThat(o.message()).contains("$50.00");
        assertThat(alpaca.orderPosts).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"12.50,12.50", "12.50,13", "12.50,0", "0,0", "12.505,11", "12.50,11.001", ",11", "12.50,"})
    void everyBuyNeedsAValidLimitAndAStopBelowIt(String limit, String stop) {
        assertThatThrownBy(() -> reviewBuy("F", "1", limit, stop)).isInstanceOf(IllegalArgumentException.class);
        assertThat(alpaca.orderPosts).isEmpty();
    }

    @Test
    void pricesUnderADollarMayHaveFourDecimals() {
        alpaca.lastPrices.put("PENY", "0.5001");
        assertThat(reviewBuy("PENY", "10", "0.5001", "0.4500").total()).isEqualByComparingTo("5.001");
    }

    @Test
    void onlyStocksAlpacaCanTrade() {
        assertThatThrownBy(() -> reviewBuy("ZZZZ", "1", "12", "11")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("ZZZZ");
        alpaca.assetClass = "us_option";
        assertThatThrownBy(() -> reviewBuy("F", "1", "12", "11")).isInstanceOf(TradeRefusedException.class);
    }

    // ── placing ──────────────────────────────────────────────────────────────

    @Test
    void placesALimitBuyWithItsStopHeldAtAlpaca() {
        TradingService.Review r = reviewBuy("F", "10", "12.60", "11.25");
        TradeOrder o = service.submit(r.id());

        assertThat(o.status()).isEqualTo(Status.ACCEPTED);
        assertThat(alpaca.orderPosts).singleElement().satisfies(b -> {
            assertThat(b.path("symbol").asString("")).isEqualTo("F");
            assertThat(b.path("qty").asString("")).isEqualTo("10");
            assertThat(b.path("side").asString("")).isEqualTo("buy");
            assertThat(b.path("type").asString("")).isEqualTo("limit");
            assertThat(b.path("limit_price").asString("")).isEqualTo("12.6");
            assertThat(b.path("time_in_force").asString("")).isEqualTo("gtc");
            assertThat(b.path("order_class").asString("")).isEqualTo("oto");
            assertThat(b.path("stop_loss").path("stop_price").asString("")).isEqualTo("11.25");
            assertThat(b.path("client_order_id").asString("")).isEqualTo(o.clientOrderId());
            assertThat(b.has("extended_hours")).isFalse();
        });
    }

    @Test
    void aDoubleClickPlacesOneOrder() throws Exception {
        long id = reviewBuy("F", "10", "12.60", "11.25").id();
        List<Object> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<TradeOrder> click = () -> service.submit(id);
            for (var f : pool.invokeAll(List.of(click, click))) {
                try {
                    results.add(f.get());
                } catch (ExecutionException e) {
                    results.add(e.getCause());
                }
            }
        }
        assertThat(alpaca.orderPosts).hasSize(1);
        assertThat(results).filteredOn(TradeOrder.class::isInstance).hasSize(1);
        assertThat(results).filteredOn(TradeRefusedException.class::isInstance).hasSize(1);
    }

    @Test
    void aReviewCannotBeReusedLater() {
        long id = reviewBuy("F", "10", "12.60", "11.25").id();
        service.submit(id);
        assertThatThrownBy(() -> service.submit(id)).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("already");
        assertThat(alpaca.orderPosts).hasSize(1);
    }

    @Test
    void anOldReviewMustBeRepeated() {
        long id = reviewBuy("F", "10", "12.60", "11.25").id();
        clock.now = clock.now.plus(Duration.ofMinutes(11));
        assertThatThrownBy(() -> service.submit(id)).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("Review the order again");
        assertThat(alpaca.orderPosts).isEmpty();
    }

    @Test
    void aPracticeReviewCannotBePlacedWithRealMoney() {
        long id = reviewBuy("F", "10", "12.60", "11.25").id();
        settings.setMode(TradingMode.REAL);
        assertThatThrownBy(() -> service.submit(id)).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("PRACTICE");
        assertThat(alpaca.orderPosts).isEmpty();
    }

    @Test
    void showsAlpacasOwnReasonWhenItRefuses() {
        alpaca.rejectNext(FakeAlpaca.any(), 403, "{\"code\":40310000,\"message\":\"insufficient buying power\"}");
        TradeOrder o = buy("F", "1", "12.60", "11.25");
        assertThat(o.status()).isEqualTo(Status.REJECTED);
        assertThat(o.message()).contains("insufficient buying power");
    }

    @Test
    void nothingWorksWhileTradingIsOff() {
        service = service("Trading is off because TRADING_MODE=OFF.");
        assertThatThrownBy(() -> reviewBuy("F", "1", "12", "11")).isInstanceOf(TradeRefusedException.class)
                .hasMessage("Trading is off because TRADING_MODE=OFF.");
        assertThatThrownBy(() -> service.submit(1)).isInstanceOf(TradeRefusedException.class);
        assertThatThrownBy(() -> service.check(1)).isInstanceOf(TradeRefusedException.class);
        assertThatThrownBy(() -> service.cancelUnfilledBuys()).isInstanceOf(TradeRefusedException.class);
        assertThat(alpaca.requests).isEmpty();
    }

    // ── unclear outcomes ─────────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(value = Fault.class, names = "SERVER_ERROR_NOT_ACCEPTED", mode = EnumSource.Mode.EXCLUDE)
    void anOrderAlpacaAcceptedWithoutAnsweringIsFoundByItsIdAndNeverResent(Fault fault) {
        alpaca.failNext(FakeAlpaca.any(), fault);
        TradeOrder o = buy("F", "10", "12.60", "11.25");

        assertThat(o.status()).isEqualTo(Status.ACCEPTED);
        assertThat(o.alpacaOrderId()).isEqualTo(alpaca.only("F", "buy").id);
        assertThat(alpaca.orderPosts).hasSize(1);
    }

    @Test
    void anUnresolvedBuyBlocksOnlyAnotherBuyOfThatStock() {
        long second = reviewBuy("F", "2", "12.60", "11.25").id();
        alpaca.failNext(FakeAlpaca.any(), Fault.SERVER_ERROR_NOT_ACCEPTED);
        TradeOrder o = buy("F", "10", "12.60", "11.25");
        assertThat(o.status()).isEqualTo(Status.UNKNOWN);

        assertThatThrownBy(() -> reviewBuy("F", "10", "12.60", "11.25")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("not confirmed");
        assertThat(service.submit(second).status()).isEqualTo(Status.NOT_SENT);
        assertThat(alpaca.orderPosts).hasSize(1);
        assertThat(buy("T", "1", "24", "22").status()).isEqualTo(Status.ACCEPTED);
    }

    @Test
    void anUnresolvedBuyStillReservesItsCash() {
        alpaca.cash = "200";
        alpaca.failNext(FakeAlpaca.any(), Fault.SERVER_ERROR_NOT_ACCEPTED);
        buy("F", "10", "12.50", "11.25"); // 125, unknown
        assertThatThrownBy(() -> reviewBuy("T", "4", "24", "22")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("$75.00");
    }

    @Test
    void checkAgainFindsAnOrderThatDidArrive() {
        alpaca.lookupsFail = true;
        alpaca.failNext(FakeAlpaca.any(), Fault.DROP_AFTER_ACCEPT);
        TradeOrder o = buy("F", "10", "12.60", "11.25");
        assertThat(o.status()).isEqualTo(Status.UNKNOWN);
        assertThatThrownBy(() -> service.check(o.id())).isInstanceOf(ProviderUnavailableException.class);
        assertThat(store.find(o.id()).orElseThrow().status()).isEqualTo(Status.UNKNOWN);

        alpaca.lookupsFail = false;
        assertThat(service.check(o.id()).status()).isEqualTo(Status.ACCEPTED);
        assertThat(alpaca.orderPosts).hasSize(1);
    }

    @Test
    void anOrderAlpacaNeverSawIsReleasedOnlyAfterTwoMinutes() {
        alpaca.failNext(FakeAlpaca.any(), Fault.SERVER_ERROR_NOT_ACCEPTED);
        TradeOrder o = buy("F", "10", "12.60", "11.25");

        clock.now = clock.now.plusSeconds(119);
        assertThat(service.check(o.id()).status()).isEqualTo(Status.UNKNOWN);

        clock.now = clock.now.plusSeconds(1);
        TradeOrder done = service.check(o.id());
        assertThat(done.status()).isEqualTo(Status.NOT_SENT);
        assertThat(done.message()).contains("no record");
        assertThat(alpaca.orderPosts).hasSize(1);
        assertThat(buy("F", "10", "12.60", "11.25").status()).isEqualTo(Status.ACCEPTED);
    }

    @Test
    void anOrderWhoseIdAlpacaAlreadyKnowsIsLookedUpNotCalledRejected() {
        TradingService.Review r = reviewBuy("F", "10", "12.60", "11.25");
        FakeAlpaca.Order existing = alpaca.add("F", "buy", "limit", 10, "12.60", null, "oto", "new");
        existing.clientId = store.find(r.id()).orElseThrow().clientOrderId();

        TradeOrder o = service.submit(r.id());

        assertThat(o.status()).isEqualTo(Status.ACCEPTED);
        assertThat(o.alpacaOrderId()).isEqualTo(existing.id);
    }

    @Test
    void anOrderStuckInTheMiddleOfBeingPlacedAlsoBlocksARepeat() {
        TradingService.Review stuck = reviewBuy("F", "10", "12.60", "11.25");
        store.claim(stuck.id(), clock.now); // as if the database went away right after the order was sent
        FakeAlpaca.Order placed = alpaca.add("F", "buy", "limit", 10, "12.60", null, "oto", "new");
        placed.clientId = store.find(stuck.id()).orElseThrow().clientOrderId();

        assertThatThrownBy(() -> reviewBuy("F", "10", "12.60", "11.25")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("not confirmed");
        assertThat(service.overview().problems()).extracting(TradeOrder::id).containsExactly(stuck.id());
        assertThat(service.check(stuck.id()).status()).isEqualTo(Status.ACCEPTED);
        assertThat(alpaca.orderPosts).isEmpty();
    }

    @Test
    void givesUpLookingInReasonableTimeWhenAlpacaHangs() {
        long id = reviewBuy("F", "10", "12.60", "11.25").id();
        alpaca.failNext(FakeAlpaca.any(), Fault.TIMEOUT_AFTER_ACCEPT);
        alpaca.lookupsHang = true;
        long start = System.nanoTime();
        assertThat(service.submit(id).status()).isEqualTo(Status.UNKNOWN);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }
}
