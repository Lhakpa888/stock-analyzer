package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.trading.FakeAlpaca.Order;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Status;
import com.lhakpa.stock_analyzer11102026.trading.TradingService.TradeRefusedException;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Shares without a working stop, "cancel all unfilled buys", and what the Trade tab shows. */
class ProtectAndCancelTest extends TradingTestBase {

    // ── protecting shares ────────────────────────────────────────────────────

    @Test
    void aPartlyFilledBuyIsShownAsUnprotected() {
        buy("F", "10", "12.60", "11.25");
        alpaca.fillBuy(alpaca.only("F", "buy"), 4);

        assertThat(service.overview().positions()).singleElement().satisfies(p -> {
            assertThat(p.unprotectedShares()).isEqualTo(4);
            assertThat(p.suggestedStop()).isEqualByComparingTo("11.25");
            assertThat(p.stops()).isEmpty();
        });
    }

    @Test
    void protectingCancelsTheRestOfThePartlyFilledBuyAndPlacesAStop() {
        buy("F", "10", "12.60", "11.25");
        Order buy = alpaca.only("F", "buy");
        alpaca.fillBuy(buy, 4);

        TradingService.Review r = reviewStop("F", "11.25");
        assertThat(r.shares()).isEqualTo(4);
        assertThat(r.estimatedLoss()).isEqualByComparingTo("5.00"); // 4 shares, 12.50 down to 11.25
        assertThat(r.warnings()).anyMatch(w -> w.contains("cancelled first"));
        assertThat(alpaca.orderPosts).hasSize(1);

        assertThat(service.submit(r.id()).status()).isEqualTo(Status.ACCEPTED);
        assertThat(buy.status).isEqualTo("canceled");
        assertThat(alpaca.protectedShares("F")).isEqualTo(4);
    }

    @Test
    void sharesBoughtWhileCancellingAreProtectedToo() {
        buy("F", "10", "12.60", "11.25");
        Order buy = alpaca.only("F", "buy");
        alpaca.fillBuy(buy, 4);
        long id = reviewStop("F", "11.25").id();
        alpaca.beforeNextCancel = () -> alpaca.fillBuy(buy, 2);

        service.submit(id);

        assertThat(alpaca.positions).containsEntry("F", 6);
        assertThat(alpaca.protectedShares("F")).isEqualTo(6);
    }

    @Test
    void aFailedReadAfterTheCancelStillPlacesTheReviewedStop() {
        buy("F", "10", "12.60", "11.25");
        alpaca.fillBuy(alpaca.only("F", "buy"), 4);
        long id = reviewStop("F", "11.25").id();
        alpaca.afterCancel = o -> alpaca.positionReadsFail = true;
        assertThat(service.submit(id).status()).isEqualTo(Status.ACCEPTED);
        assertThat(alpaca.protectedShares("F")).isEqualTo(4);
    }

    @Test
    void checkingAgainNeverCallsADeadStopAccepted() {
        alpaca.hold("F", 10, null);
        alpaca.failNext(FakeAlpaca.stopSell(), FakeAlpaca.Fault.SERVER_ERROR_AFTER_ACCEPT);
        alpaca.lookupsFail = true;
        TradeOrder o = service.submit(reviewStop("F", "11.25").id());
        assertThat(o.status()).isEqualTo(Status.UNKNOWN);
        alpaca.only("F", "sell").status = "rejected";
        alpaca.lookupsFail = false;

        TradeOrder checked = service.check(o.id());

        assertThat(checked.status()).isEqualTo(Status.REJECTED);
        assertThat(checked.message()).contains("rejected");
    }

    @Test
    void noSecondStopWhenTheBuyFillsCompletelyAtThatMoment() {
        buy("F", "10", "12.60", "11.25");
        Order buy = alpaca.only("F", "buy");
        alpaca.fillBuy(buy, 4);
        long id = reviewStop("F", "11.25").id();
        alpaca.beforeNextCancel = () -> alpaca.fillBuy(buy, 6);

        TradeOrder o = service.submit(id);

        assertThat(o.status()).isEqualTo(Status.NOT_SENT);
        assertThat(o.message()).contains("already");
        assertThat(alpaca.protectedShares("F")).isEqualTo(10);
        assertThat(alpaca.orderPosts).hasSize(1);
    }

    @Test
    void aStopMustBeBelowThePriceAndOnUnprotectedShares() {
        alpaca.hold("F", 10, null);
        assertThatThrownBy(() -> reviewStop("F", "12.50")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("below the last price");
        assertThatThrownBy(() -> reviewStop("F", null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.submit(reviewStop("F", "11.00").id()).status()).isEqualTo(Status.ACCEPTED);
        assertThatThrownBy(() -> reviewStop("F", "11.00")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("already");
        assertThatThrownBy(() -> reviewStop("T", "11.00")).isInstanceOf(TradeRefusedException.class);
    }

    // ── cancel all unfilled buys ─────────────────────────────────────────────

    @Test
    void cancelsEveryUnfilledBuyAndNoStop() {
        Order stop = alpaca.hold("T", 5, "22");
        buy("F", "10", "12.00", "11.25");
        buy("T", "2", "24.00", "22.00");
        Order outside = alpaca.add("KO", "buy", "limit", 1, "50", null, "", "new");

        TradingService.CancelResult r = service.cancelUnfilledBuys();

        assertThat(r.cancelled()).isEqualTo(3);
        assertThat(r.problems()).isEmpty();
        assertThat(alpaca.open("F", "buy")).isEmpty();
        assertThat(alpaca.open("T", "buy")).isEmpty();
        assertThat(outside.status).isEqualTo("canceled");
        assertThat(stop.status).isEqualTo("new");
        // Alpaca's "cancel all orders" would remove protective stops as well
        assertThat(alpaca.requests).doesNotContain("DELETE /v2/orders");
    }

    @Test
    void cancellingAPartlyFilledBuyPlacesAStopForTheSharesAlreadyBought() {
        buy("F", "10", "12.60", "11.25");
        alpaca.fillBuy(alpaca.only("F", "buy"), 4);

        TradingService.CancelResult r = service.cancelUnfilledBuys();

        assertThat(r.cancelled()).isEqualTo(1);
        assertThat(r.problems()).isEmpty();
        assertThat(alpaca.protectedShares("F")).isEqualTo(4);
        assertThat(alpaca.only("F", "sell").stopPrice).isEqualTo("11.25");
    }

    @Test
    void aFailedReadHalfwayStillProtectsTheBoughtSharesAndCancelsTheOtherBuys() {
        buy("F", "10", "12.60", "11.25");
        alpaca.fillBuy(alpaca.only("F", "buy"), 4);
        buy("T", "2", "24.00", "22.00");
        Order partlyFilledToo = alpaca.only("T", "buy");
        alpaca.fillBuy(partlyFilledToo, 1);
        alpaca.afterCancel = o -> alpaca.positionReadsFail = true;

        TradingService.CancelResult r = service.cancelUnfilledBuys();

        assertThat(r.cancelled()).isEqualTo(2);
        assertThat(r.problems()).isEmpty();
        assertThat(alpaca.protectedShares("F")).isEqualTo(4);
        assertThat(alpaca.protectedShares("T")).isEqualTo(1);
    }

    @Test
    void cancellingNeverPlacesAStopAboveThePrice() {
        buy("F", "10", "12.60", "11.25");
        alpaca.fillBuy(alpaca.only("F", "buy"), 4);
        alpaca.lastPrices.put("F", "11.00");
        TradingService.CancelResult r = service.cancelUnfilledBuys();
        assertThat(r.cancelled()).isEqualTo(1);
        assertThat(r.problems()).singleElement().asString().contains("4 shares have NO STOP").contains("$11.25");
        assertThat(alpaca.orderPosts).hasSize(1);
    }

    @Test
    void reportsBuysItCouldNotCancelOrProtect() {
        buy("F", "10", "12.60", "11.25");
        alpaca.cancelsComplete = false;
        TradingService.CancelResult r = service.cancelUnfilledBuys();
        assertThat(r.cancelled()).isZero();
        assertThat(r.problems()).singleElement().asString().contains("F").contains("not confirm");
    }

    @Test
    void aBuyThatClosesAShortPositionIsLeftAlone() {
        alpaca.positions.put("F", -5);
        Order cover = alpaca.add("F", "buy", "stop", 5, null, "15", "", "new");
        cover.positionIntent = "buy_to_close";
        assertThat(service.cancelUnfilledBuys().cancelled()).isZero();
        assertThat(cover.status).isEqualTo("new");
    }

    // ── overview ─────────────────────────────────────────────────────────────

    @Test
    void overviewShowsCashPositionsStopsOrdersAndHistory() {
        alpaca.cash = "1000";
        alpaca.hold("F", 10, "11.25");
        buy("T", "5", "24.00", "22.00");

        TradingService.Overview v = service.overview();

        assertThat(v.mode()).isEqualTo(TradingMode.PRACTICE);
        assertThat(v.offReason()).isNull();
        assertThat(v.maxOrderUsd()).isEqualByComparingTo("1000");
        assertThat(v.marketOpen()).isTrue();
        assertThat(v.cash()).isEqualByComparingTo("1000");
        assertThat(v.availableCash()).isEqualByComparingTo("880");
        assertThat(v.positions()).singleElement().satisfies(p -> {
            assertThat(p.symbol()).isEqualTo("F");
            assertThat(p.shares()).isEqualByComparingTo("10");
            assertThat(p.unprotectedShares()).isZero();
            assertThat(p.stops()).singleElement().satisfies(s -> {
                assertThat(s.stopPrice()).isEqualByComparingTo("11.25");
                assertThat(s.expiresAt()).isEqualTo(Instant.parse("2027-03-29T20:00:00Z"));
            });
        });
        assertThat(v.openOrders()).extracting(o -> o.symbol() + " " + o.side() + " " + o.type() + " " + o.status())
                .containsExactlyInAnyOrder("F sell stop new", "T buy limit new", "T sell stop held");
        assertThat(v.history()).extracting(TradingService.OrderView::symbol).contains("F", "T");
        assertThat(v.problems()).isEmpty();
    }

    @Test
    void overviewListsOrdersThatWereNotPlaced() {
        alpaca.rejectNext(FakeAlpaca.any(), 403, "{\"message\":\"insufficient buying power\"}");
        buy("F", "1", "12.60", "11.25");
        assertThat(service.overview().problems()).singleElement()
                .satisfies(o -> assertThat(o.message()).contains("insufficient buying power"));
    }

    @Test
    void overviewExplainsWhyTradingIsOffWithoutAskingAlpaca() {
        service = service("Trading is off because TRADING_MODE=OFF.");
        TradingService.Overview v = service.overview();
        assertThat(v.offReason()).isEqualTo("Trading is off because TRADING_MODE=OFF.");
        assertThat(v.positions()).isEmpty();
        assertThat(alpaca.requests).isEmpty();
    }

    @Test
    void lookingAtTheOverviewNeverPlacesOrCancelsAnything() {
        buy("F", "10", "12.60", "11.25");
        alpaca.fillBuy(alpaca.only("F", "buy"), 4);
        alpaca.requests.clear();
        service.overview();
        assertThat(alpaca.requests).isNotEmpty().allMatch(r -> r.startsWith("GET "));
    }
}
