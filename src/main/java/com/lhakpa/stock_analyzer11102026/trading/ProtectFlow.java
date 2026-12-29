package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.Order;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Status;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Stops for shares that have none, and cancelling unfilled buys without leaving bought shares unprotected. */
class ProtectFlow {

    private final AlpacaTradingClient client;
    private final TradeOrderStore store;
    private final OrderDesk desk;

    ProtectFlow(AlpacaTradingClient client, TradeOrderStore store, OrderDesk desk) {
        this.client = client;
        this.store = store;
        this.desk = desk;
    }

    /** Cancels the rest of any partly filled buy, then places a stop on every share that has none. */
    TradeOrder place(TradeOrder o) {
        for (Order buy : desk.holding(o.symbol()).partlyFilledBuys()) {
            if (desk.cancel(buy).isEmpty()) {
                return desk.finish(o, Status.NOT_SENT, "Alpaca did not confirm that the rest of the buy was cancelled, "
                        + "so no stop was placed. Try again.");
            }
        }
        long shares = o.shares();
        try {
            shares = desk.holding(o.symbol()).unprotectedShares();
        } catch (ProviderUnavailableException e) {
            // the buy may be cancelled already, so place the reviewed stop; Alpaca refuses it if fewer shares are free
        }
        return shares == 0 ? desk.finish(o, Status.NOT_SENT, "Every share already has a stop, so no other was needed.")
                : desk.sendStop(store.changeShares(o.id(), shares));
    }

    /** One buy at a time. Alpaca's own "cancel all orders" would cancel the protective stops too. */
    TradingService.CancelResult cancelUnfilledBuys() {
        int cancelled = 0;
        List<String> problems = new ArrayList<>();
        for (Order buy : TradingService.openBuys(client.openOrders())) {
            if ("buy_to_close".equals(buy.positionIntent())) {
                continue; // it limits the loss on a short position opened outside this app
            }
            Optional<Order> end = desk.cancel(buy);
            if (end.isEmpty()) {
                problems.add(buy.symbol() + ": Alpaca did not confirm the cancel. Check the open orders.");
            } else if ("filled".equals(end.get().status())) {
                problems.add(buy.symbol() + ": the buy filled before it could be cancelled.");
            } else {
                cancelled++;
                String problem = protectBought(buy, end.get());
                if (problem != null) {
                    problems.add(problem);
                }
            }
        }
        return new TradingService.CancelResult(cancelled, List.copyOf(problems));
    }

    /** Cancelling a partly filled buy cancels its stop too, so the shares already bought need a new one. */
    private String protectBought(Order buy, Order end) {
        if (end.filledQty().signum() == 0) {
            return null;
        }
        BigDecimal stopPrice = buy.legs().stream().map(Order::stopPrice).filter(Objects::nonNull).findFirst().orElse(null);
        long shares = Holding.whole(end.filledQty());
        boolean tooHigh = false;
        try {
            Holding h = desk.holding(buy.symbol());
            shares = Math.min(shares, h.unprotectedShares());
            tooHigh = stopPrice != null && !h.belowPrice(stopPrice);
        } catch (ProviderUnavailableException e) {
            // these shares were just bought; a stop on them matters more than this double check
        }
        if (shares == 0) {
            return null;
        }
        if (stopPrice == null || tooHigh) {
            return buy.symbol() + ": " + shares + " shares have NO STOP. " + (tooHigh ? "The price is already at or below "
                    + "your stop of " + TradingService.usd(stopPrice) + ". Sell them or add a lower stop below."
                    : "Add one below.");
        }
        TradeOrder stop = desk.placeStop(buy.symbol(), shares, stopPrice);
        return stop.status() == Status.ACCEPTED ? null : buy.symbol() + ":" + SellFlow.noStop(shares, stop);
    }
}
