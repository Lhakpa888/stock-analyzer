package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.trading.FakeAlpaca.Fault;
import com.lhakpa.stock_analyzer11102026.trading.FakeAlpaca.Order;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Status;
import com.lhakpa.stock_analyzer11102026.trading.TradingService.TradeRefusedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SellTest extends TradingTestBase {

    List<String> sentTypes() {
        return alpaca.orderPosts.stream().map(b -> b.path("type").asString("") + " " + b.path("qty").asString(""))
                .toList();
    }

    // ── review ───────────────────────────────────────────────────────────────

    @Test
    void reviewOfAPartialSellShowsTheMoneyAndTheStopThatStays() {
        alpaca.hold("F", 10, "11.25");
        TradingService.Review r = reviewSell("F", "4");

        assertThat(r.shares()).isEqualTo(4);
        assertThat(r.price()).isEqualByComparingTo("12.50");
        assertThat(r.total()).isEqualByComparingTo("50");
        assertThat(r.stopPrice()).isEqualByComparingTo("11.25");
        assertThat(r.keptShares()).isEqualTo(6);
        assertThat(r.estimatedLoss()).isEqualByComparingTo("7.50"); // 6 kept shares, 12.50 down to 11.25
        assertThat(alpaca.orderPosts).isEmpty();
        assertThat(alpaca.requests).noneMatch(q -> q.startsWith("DELETE"));
    }

    @Test
    void reviewOfAFullSellKeepsNothing() {
        alpaca.hold("F", 10, "11.25");
        TradingService.Review r = reviewSell("F", "10");
        assertThat(r.keptShares()).isZero();
        assertThat(r.estimatedLoss()).isNull();
        assertThat(r.expiresOn()).isNull();
    }

    @Test
    void theDollarCapNeverBlocksASell() {
        settings.setMaxOrderUsd(BigDecimal.ONE);
        alpaca.hold("F", 1000, "11.25");
        assertThat(sell("F", "1000").status()).isEqualTo(Status.ACCEPTED);
    }

    @Test
    void neverSellsMoreThanIsHeld() {
        assertThatThrownBy(() -> reviewSell("F", "1")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("do not hold");
        alpaca.hold("F", 10, "11.25");
        assertThatThrownBy(() -> reviewSell("F", "11")).isInstanceOf(TradeRefusedException.class)
                .hasMessage("You can sell at most 10 of F. That is every whole share you hold.");
        assertThatThrownBy(() -> reviewSell("F", "1.5")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aShortPositionCannotBeSold() {
        alpaca.positions.put("F", -5);
        assertThatThrownBy(() -> reviewSell("F", "1")).isInstanceOf(TradeRefusedException.class);
    }

    @Test
    void onlyStocksCanBeSold() {
        alpaca.hold("F", 1, null);
        alpaca.assetClass = "us_option";
        assertThatThrownBy(() -> reviewSell("F", "1")).isInstanceOf(TradeRefusedException.class);
    }

    @Test
    void sellsOnlyDuringRegularHours() {
        alpaca.hold("F", 10, "11.25");
        long id = reviewSell("F", "10").id();
        alpaca.marketOpen = false;

        assertThatThrownBy(() -> reviewSell("F", "10")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("market is closed");
        assertThat(service.submit(id).status()).isEqualTo(Status.NOT_SENT);
        assertThat(alpaca.orderPosts).isEmpty();
        assertThat(alpaca.protectedShares("F")).isEqualTo(10);
    }

    @Test
    void doesNotStartASellInTheLastMinute() {
        alpaca.hold("F", 10, "11.25");
        alpaca.now = Instant.parse("2026-12-29T20:59:15Z"); // a market order sent after 16:00 would wait overnight
        assertThatThrownBy(() -> reviewSell("F", "10")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("market is closed");
    }

    // ── placing ──────────────────────────────────────────────────────────────

    @Test
    void sellingEverythingCancelsTheStopFirst() {
        Order stop = alpaca.hold("F", 10, "11.25");
        TradeOrder o = sell("F", "10");

        assertThat(o.status()).isEqualTo(Status.ACCEPTED);
        assertThat(o.message()).contains("Sold 10");
        assertThat(stop.status).isEqualTo("canceled");
        assertThat(sentTypes()).containsExactly("market 10");
        assertThat(alpaca.requests.indexOf("DELETE /v2/orders/" + stop.id))
                .isLessThan(alpaca.requests.indexOf("POST /v2/orders"));
        assertThat(alpaca.positions).doesNotContainKey("F");
        assertThat(alpaca.open("F", "sell")).isEmpty();
    }

    @Test
    void aPartialSellProtectsTheKeptSharesBeforeSelling() {
        alpaca.hold("F", 10, "11.25");
        TradeOrder o = sell("F", "4");

        assertThat(o.status()).isEqualTo(Status.ACCEPTED);
        assertThat(sentTypes()).containsExactly("stop 6", "market 4");
        assertThat(alpaca.positions).containsEntry("F", 6);
        Order kept = alpaca.only("F", "sell");
        assertThat(kept.qty).isEqualTo(6);
        assertThat(kept.stopPrice).isEqualTo("11.25");
        assertThat(kept.tif).isEqualTo("gtc");
    }

    @Test
    void aPositionWithoutAStopCanStillBeSold() {
        alpaca.hold("F", 10, null);
        assertThat(reviewSell("F", "4").warnings()).anyMatch(w -> w.contains("no stop"));
        assertThat(sell("F", "4").status()).isEqualTo(Status.ACCEPTED);
        assertThat(sentTypes()).containsExactly("market 4");
    }

    @Test
    void severalStopsBecomeOneAtTheHighestPrice() {
        alpaca.hold("F", 6, "11.00");
        alpaca.hold("F", 4, "11.50");
        TradingService.Review r = reviewSell("F", "3");
        assertThat(r.stopPrice()).isEqualByComparingTo("11.50");
        assertThat(r.warnings()).anyMatch(w -> w.contains("2 stops"));
        service.submit(r.id());
        assertThat(alpaca.only("F", "sell").qty).isEqualTo(7);
    }

    @Test
    void aStopChangedSinceTheReviewStopsTheSell() {
        Order stop = alpaca.hold("F", 10, "11.25");
        long id = reviewSell("F", "4").id();
        stop.stopPrice = "11.90";
        TradeOrder o = service.submit(id);
        assertThat(o.status()).isEqualTo(Status.NOT_SENT);
        assertThat(o.message()).contains("Review the order again");
        assertThat(alpaca.protectedShares("F")).isEqualTo(10);
    }

    @Test
    void anotherKindOfSellOrderMustBeCancelledAtAlpacaFirst() {
        alpaca.hold("F", 10, null);
        alpaca.add("F", "sell", "limit", 10, "15", null, "", "new");
        assertThatThrownBy(() -> reviewSell("F", "10")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("limit sell");
    }

    // ── open buys of the same stock ──────────────────────────────────────────

    @Test
    void anUnfilledBuyWithItsOwnStopStaysOpen() {
        alpaca.hold("F", 10, "11.25");
        buy("F", "5", "12.00", "11.00");
        assertThat(sell("F", "10").status()).isEqualTo(Status.ACCEPTED);
        assertThat(alpaca.open("F", "buy")).hasSize(1);
    }

    @Test
    void aBuyWithItsOwnStopIsRecognisedEvenWhenAlpacaDoesNotListTheStop() {
        alpaca.hold("F", 10, "11.25");
        Order buy = alpaca.add("F", "buy", "limit", 5, "12.00", null, "oto", "new");
        sell("F", "10");
        assertThat(buy.status).isEqualTo("new");
    }

    @Test
    void aPlainBuyThatWouldBlockTheSellIsCancelledFirstAndTheReviewSaysSo() {
        alpaca.hold("F", 10, "11.25");
        Order plain = alpaca.add("F", "buy", "limit", 5, "12.00", null, "", "new");
        TradingService.Review r = reviewSell("F", "10");
        assertThat(r.warnings()).anyMatch(w -> w.contains("cancelled first"));

        assertThat(service.submit(r.id()).status()).isEqualTo(Status.ACCEPTED);
        assertThat(plain.status).isEqualTo("canceled");
    }

    @Test
    void aPartlyFilledBuyIsCancelledFirstAndTheKeptSharesGetItsStop() {
        buy("F", "10", "12.60", "11.25");
        Order buy = alpaca.only("F", "buy");
        alpaca.fillBuy(buy, 6);

        TradeOrder o = sell("F", "2");

        assertThat(o.status()).isEqualTo(Status.ACCEPTED);
        assertThat(buy.status).isEqualTo("canceled");
        assertThat(alpaca.positions).containsEntry("F", 4);
        assertThat(alpaca.protectedShares("F")).isEqualTo(4);
    }

    /** 100 shares with a working stop at $8, and a buy whose own stop at $9.50 waits because only 1 of 10 is filled. */
    Order oldSharesAndAPartlyFilledBuy() {
        alpaca.hold("F", 100, "8.00");
        buy("F", "10", "10.00", "9.50");
        Order buy = alpaca.only("F", "buy");
        alpaca.fillBuy(buy, 1);
        return buy;
    }

    @Test
    void aWaitingStopAboveThePriceNeverReplacesAWorkingOne() {
        oldSharesAndAPartlyFilledBuy();
        alpaca.lastPrices.put("F", "9.40"); // a stop at 9.50 would be refused or sell the kept shares at once
        TradingService.Review r = reviewSell("F", "10");
        assertThat(r.stopPrice()).isEqualByComparingTo("8.00");

        assertThat(service.submit(r.id()).status()).isEqualTo(Status.ACCEPTED);
        assertThat(alpaca.only("F", "sell").stopPrice).isEqualTo("8");
        assertThat(alpaca.protectedShares("F")).isEqualTo(91);
    }

    @Test
    void nothingIsCancelledWhenThePriceFallsBelowTheReviewedStop() {
        Order buy = oldSharesAndAPartlyFilledBuy();
        alpaca.lastPrices.put("F", "9.60");
        TradingService.Review r = reviewSell("F", "10");
        assertThat(r.stopPrice()).isEqualByComparingTo("9.50");
        assertThat(r.warnings()).anyMatch(w -> w.contains("one stop at $9.50"));
        alpaca.lastPrices.put("F", "9.40");

        TradeOrder o = service.submit(r.id());

        assertThat(o.status()).isEqualTo(Status.NOT_SENT);
        assertThat(o.message()).contains("Review the order again");
        assertThat(buy.status).isEqualTo("partially_filled");
        assertThat(alpaca.protectedShares("F")).isEqualTo(100);
    }

    @Test
    void theReviewSaysSoWhenTheOnlyStopIsAlreadyAboveThePrice() {
        buy("F", "10", "12.60", "11.25");
        alpaca.fillBuy(alpaca.only("F", "buy"), 6);
        alpaca.lastPrices.put("F", "11.00");
        TradingService.Review r = reviewSell("F", "2");
        assertThat(r.stopPrice()).isNull();
        assertThat(r.warnings()).anyMatch(w -> w.contains("have no stop"));
        service.submit(r.id());
        assertThat(sentTypes()).containsExactly("limit 10", "market 2");
    }

    @Test
    void saysThatTheBuyWasCancelledWhenTheSellThenStops() {
        buy("F", "10", "12.60", "11.25");
        alpaca.fillBuy(alpaca.only("F", "buy"), 6);
        alpaca.afterCancel = o -> alpaca.positionReadsFail = true;
        TradeOrder o = sell("F", "2");
        assertThat(o.status()).isEqualTo(Status.NOT_SENT);
        assertThat(o.message()).contains("Nothing was sold").contains("open buy was cancelled");
    }

    // ── a sell that goes wrong ───────────────────────────────────────────────

    @Test
    void aRefusedSellPutsTheStopBack() {
        alpaca.hold("F", 10, "11.25");
        alpaca.rejectNext(FakeAlpaca.marketSell(), 403, "{\"message\":\"trading is halted\"}");
        TradeOrder o = sell("F", "10");

        assertThat(o.status()).isEqualTo(Status.REJECTED);
        assertThat(o.message()).contains("trading is halted").contains("put back");
        assertThat(alpaca.positions).containsEntry("F", 10);
        assertThat(alpaca.protectedShares("F")).isEqualTo(10);
        assertThat(alpaca.only("F", "sell").stopPrice).isEqualTo("11.25");
    }

    @Test
    void aRefusedPartialSellLeavesEveryShareProtected() {
        alpaca.hold("F", 10, "11.25");
        alpaca.rejectNext(FakeAlpaca.marketSell(), 403, "{\"message\":\"trading is halted\"}");
        sell("F", "4");
        assertThat(alpaca.protectedShares("F")).isEqualTo(10);
    }

    @Test
    void saysSoLoudlyWhenTheStopCannotBePutBack() {
        alpaca.hold("F", 10, "11.25");
        alpaca.rejectNext(FakeAlpaca.marketSell(), 403, "{\"message\":\"trading is halted\"}");
        alpaca.rejectNext(FakeAlpaca.stopSell(), 403, "{\"message\":\"stop refused\"}");
        TradeOrder o = sell("F", "10");
        assertThat(o.message()).contains("NO STOP").contains("stop refused");
    }

    @Test
    void theSellStillGoesAheadWhenTheKeptSharesStopIsRefused() {
        alpaca.hold("F", 10, "11.25");
        alpaca.rejectNext(FakeAlpaca.stopSell(), 403, "{\"message\":\"stop refused\"}");
        TradeOrder o = sell("F", "4");
        assertThat(o.status()).isEqualTo(Status.ACCEPTED);
        assertThat(alpaca.positions).containsEntry("F", 6);
        assertThat(o.message()).contains("NO STOP").contains("6");
    }

    @Test
    void aSellAlpacaCancelsAfterAcceptingItPutsTheStopBack() {
        alpaca.hold("F", 10, "11.25");
        alpaca.marketSellsFill = false;
        alpaca.onAcceptedMarketSell = o -> {
            o.filled = 3;
            alpaca.positions.put("F", 7);
            o.status = "canceled";
        };
        TradeOrder o = sell("F", "10");
        assertThat(o.message()).contains("3 of 10");
        assertThat(alpaca.protectedShares("F")).isEqualTo(7);
    }

    @Test
    void aSellThatIsStillWorkingIsReportedAndNotTouched() {
        alpaca.hold("F", 10, "11.25");
        alpaca.marketSellsFill = false;
        TradeOrder o = sell("F", "10");
        assertThat(o.status()).isEqualTo(Status.ACCEPTED);
        assertThat(o.message()).contains("not filled yet");
        assertThat(sentTypes()).containsExactly("market 10");
    }

    @Test
    void nothingIsSoldWhenTheStopCancelIsNotConfirmed() {
        alpaca.hold("F", 10, "11.25");
        alpaca.cancelsComplete = false;
        TradeOrder o = sell("F", "10");
        assertThat(o.status()).isEqualTo(Status.NOT_SENT);
        // the cancel can still go through later, and nothing in the app acts without a click
        assertThat(o.message()).contains("not confirm").contains("10 shares").contains("NO STOP").contains("$11.25");
        assertThat(alpaca.orderPosts).isEmpty();
    }

    @Test
    void nothingIsSoldWhenTheStopSellsTheSharesAtThatMoment() {
        Order stop = alpaca.hold("F", 10, "11.25");
        long id = reviewSell("F", "10").id();
        alpaca.beforeNextCancel = () -> alpaca.fillSell(stop);
        TradeOrder o = service.submit(id);
        assertThat(o.status()).isEqualTo(Status.NOT_SENT);
        assertThat(o.message()).contains("stop");
        assertThat(alpaca.orderPosts).isEmpty();
    }

    @Test
    void stopsAlreadyCancelledArePutBackWhenALaterOneCannotBe() {
        alpaca.hold("F", 6, "11.00");
        Order second = alpaca.hold("F", 4, "11.50");
        long id = reviewSell("F", "10").id();
        alpaca.afterCancel = o -> alpaca.cancelsComplete = false; // the first cancel works, the next one hangs
        TradeOrder o = service.submit(id);
        assertThat(o.status()).isEqualTo(Status.NOT_SENT);
        assertThat(sentTypes()).noneMatch(t -> t.startsWith("market"));
        assertThat(alpaca.orders.values().stream().filter(s -> s.open() && s.type.equals("stop")).mapToInt(s -> s.qty)
                .sum()).isEqualTo(10);
        assertThat(second).isNotNull();
    }

    // ── unclear sells ────────────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(value = Fault.class, names = "SERVER_ERROR_NOT_ACCEPTED", mode = EnumSource.Mode.EXCLUDE)
    void aSellAlpacaAcceptedWithoutAnsweringIsNeverSentTwice(Fault fault) {
        alpaca.hold("F", 10, "11.25");
        alpaca.failNext(FakeAlpaca.marketSell(), fault);
        TradeOrder o = sell("F", "4");
        assertThat(o.status()).isEqualTo(Status.ACCEPTED);
        assertThat(sentTypes()).containsExactly("stop 6", "market 4");
        assertThat(alpaca.positions).containsEntry("F", 6);
        assertThat(alpaca.protectedShares("F")).isEqualTo(6);
    }

    @Test
    void anUnresolvedSellBlocksAnotherAndTheStopComesBackOnceAlpacaHasNoRecordOfIt() {
        alpaca.hold("F", 10, "11.25");
        alpaca.failNext(FakeAlpaca.marketSell(), Fault.SERVER_ERROR_NOT_ACCEPTED);
        TradeOrder o = sell("F", "4");
        assertThat(o.status()).isEqualTo(Status.UNKNOWN);
        assertThat(alpaca.protectedShares("F")).isEqualTo(6); // the kept shares were protected before the sell
        assertThatThrownBy(() -> reviewSell("F", "4")).isInstanceOf(TradeRefusedException.class)
                .hasMessageContaining("not confirmed");

        assertThat(service.check(o.id()).status()).isEqualTo(Status.UNKNOWN);
        clock.now = clock.now.plusSeconds(120);
        TradeOrder done = service.check(o.id());

        assertThat(done.status()).isEqualTo(Status.NOT_SENT);
        assertThat(done.message()).contains("put back");
        assertThat(alpaca.protectedShares("F")).isEqualTo(10);
        assertThat(sentTypes()).containsExactly("stop 6", "market 4", "stop 4");
        assertThat(sell("F", "4").status()).isEqualTo(Status.ACCEPTED);
    }

    @Test
    void anUnresolvedBuyDoesNotBlockASell() {
        alpaca.hold("F", 10, "11.25");
        alpaca.failNext(FakeAlpaca.any(), Fault.SERVER_ERROR_NOT_ACCEPTED);
        assertThat(buy("F", "1", "12.60", "11.25").status()).isEqualTo(Status.UNKNOWN);
        assertThat(sell("F", "10").status()).isEqualTo(Status.ACCEPTED);
    }

    @Test
    void aSellCutOffByARestartBeforeAnythingWasSentPutsNothingBackTwice() {
        alpaca.hold("F", 10, "11.25");
        long id = reviewSell("F", "10").id();
        store.claim(id, clock.now);
        store.markInterrupted(clock.now);
        clock.now = clock.now.plusSeconds(120);
        assertThat(service.check(id).status()).isEqualTo(Status.NOT_SENT);
        assertThat(alpaca.orderPosts).isEmpty(); // the stop was still there
    }
}
