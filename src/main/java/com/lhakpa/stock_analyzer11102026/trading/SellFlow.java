package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.MarketClock;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.Order;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Kind;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Status;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Selling shares that a stop is holding. Alpaca refuses to sell them until the stop is cancelled, so the order of
 * steps matters: confirm the cancel, put a stop on the shares that stay, sell, and put the stop back if the sell fails.
 */
class SellFlow {

    /** A market order sent after the close would wait overnight without a stop, so stop selling just before it. */
    private static final Duration BEFORE_CLOSE = Duration.ofMinutes(1);

    private final AlpacaTradingClient client;
    private final TradeOrderStore store;
    private final OrderDesk desk;

    SellFlow(AlpacaTradingClient client, TradeOrderStore store, OrderDesk desk) {
        this.client = client;
        this.store = store;
        this.desk = desk;
    }

    /** Why this sell is not allowed, or null. There is no dollar limit on sells. */
    String refusal(Holding h, long shares, TradingMode mode, long orderId) {
        MarketClock market = client.clock();
        if (!market.open() || !market.now().plus(BEFORE_CLOSE).isBefore(market.nextClose())) {
            return "The market is closed. Sells are market orders and are sent only during regular hours.";
        }
        if (store.unresolved(mode, orderId).stream().anyMatch(o -> o.kind() == Kind.SELL && o.symbol().equals(h.symbol()))) {
            return "An earlier sell of " + h.symbol() + " is not confirmed yet. Click Check again on it first.";
        }
        if (h.shares() == 0) {
            return "You do not hold any whole shares of " + h.symbol() + ".";
        }
        if (shares > h.shares()) {
            return "You can sell at most " + h.shares() + " of " + h.symbol() + ". That is every whole share you hold.";
        }
        return h.otherSells().stream().findFirst().map(o -> "There is already an open " + o.type() + " sell order for "
                + h.symbol() + " (" + o.status() + "). Wait for it to finish or cancel it at Alpaca first.").orElse(null);
    }

    TradeOrder place(TradeOrder o) {
        Holding h = desk.holding(o.symbol());
        String refusal = refusal(h, o.shares(), o.mode(), o.id());
        if (refusal != null) {
            return desk.finish(o, Status.NOT_SENT, refusal);
        }
        if (!samePrice(h.stopPrice(), o.stopPrice())) {
            return desk.finish(o, Status.NOT_SENT, "The stop for these shares is no longer the one you reviewed. "
                    + "Review the order again.");
        }
        String buyNote = "";
        for (Order buy : h.buysInTheWay()) {
            if (desk.cancel(buy).isEmpty()) {
                return desk.finish(o, Status.NOT_SENT, "Alpaca did not confirm that your open buy was cancelled. "
                        + "Nothing was sold." + buyNote);
            }
            buyNote = " Your open buy was cancelled.";
        }
        List<Order> cancelled = new ArrayList<>();
        try {
            for (Order stop : desk.holding(o.symbol()).stops()) {
                Optional<Order> end = desk.cancel(stop);
                if (end.isEmpty() || !"canceled".equals(end.get().status())) {
                    return desk.finish(o, Status.NOT_SENT, (end.isEmpty() ? cancelUnclear(stop)
                            : "Your stop was already " + end.get().status() + ", so nothing more was sold.")
                            + buyNote + putBack(cancelled));
                }
                cancelled.add(end.get());
            }
            return sellFreedShares(o, desk.holding(o.symbol()).shares());
        } catch (ProviderUnavailableException e) {
            // a read failed before the sell was sent; after sending, nothing below throws
            return desk.finish(o, Status.NOT_SENT, "Nothing was sold: " + e.getMessage() + "." + buyNote
                    + putBack(cancelled));
        }
    }

    /** The cancel may still go through later, and this app never places a stop without a click. */
    private static String cancelUnclear(Order stop) {
        return "Alpaca did not confirm that your stop was cancelled, so nothing was sold. WARNING: the cancel may still "
                + "go through and leave " + Holding.whole(Holding.unfilled(stop)) + " shares with NO STOP. Click Refresh "
                + "in a moment, and add a stop at " + TradingService.usd(stop.stopPrice()) + " if it is missing.";
    }

    private TradeOrder sellFreedShares(TradeOrder o, long held) {
        if (held < o.shares()) {
            return desk.finish(o, Status.NOT_SENT, "You now hold " + held + " shares, so nothing was sold."
                    + restoreStop(o, held));
        }
        String keptNote = "";
        long kept = held - o.shares();
        if (kept > 0 && o.stopPrice() != null) {
            TradeOrder stop = desk.placeStop(o.symbol(), kept, o.stopPrice());
            keptNote = stop.status() == Status.ACCEPTED ? "" : noStop(kept, stop);
        }
        TradeOrder sent = desk.sendSell(o);
        return switch (sent.status()) {
            case ACCEPTED -> settle(sent, keptNote);
            case UNKNOWN -> desk.finish(sent, Status.UNKNOWN, sent.message() + " These " + o.shares() + " shares may have "
                    + "no stop. Click Check again; if Alpaca still has no record of the sell after "
                    + TradingService.UNKNOWN_FINAL.toMinutes() + " minutes, your stop is put back." + keptNote);
            default -> desk.finish(sent, sent.status(), sent.message() + restoreStop(o, o.shares()) + keptNote);
        };
    }

    /** Waits for an accepted sell to finish and puts the stop back on any shares it did not sell. */
    TradeOrder settle(TradeOrder o, String note) {
        Optional<Order> end = desk.awaitFinished(o.alpacaOrderId());
        String result;
        if (end.isEmpty()) {
            result = "Alpaca accepted the sell, but it is not filled yet. Its shares have no stop while it waits.";
        } else {
            long sold = Holding.whole(end.get().filledQty());
            BigDecimal price = end.get().filledAvgPrice();
            String at = price == null ? "" : " at about " + TradingService.usd(price);
            result = sold >= o.shares() ? "Sold " + sold + " " + o.symbol() + at + "."
                    : "Alpaca ended the sell (" + end.get().status() + ") after " + sold + " of " + o.shares()
                    + " shares." + restoreStop(o, o.shares() - sold);
        }
        return desk.finish(o, Status.ACCEPTED, result + note);
    }

    /** Puts the reviewed stop back on up to this many shares, never more than are left without one. */
    String restoreStop(TradeOrder o, long shares) {
        long missing = shares;
        try {
            missing = Math.min(shares, desk.holding(o.symbol()).unprotectedShares());
        } catch (ProviderUnavailableException e) {
            // these shares were held a moment ago; a stop on them matters more than this double check
        }
        if (missing == 0) {
            return "";
        }
        if (o.stopPrice() == null) {
            return " Your " + missing + " shares had no stop and still have none.";
        }
        TradeOrder stop = desk.placeStop(o.symbol(), missing, o.stopPrice());
        return stop.status() == Status.ACCEPTED ? " Your stop at " + TradingService.usd(o.stopPrice())
                + " was put back on " + missing + " shares." : noStop(missing, stop);
    }

    private String putBack(List<Order> cancelled) {
        StringBuilder out = new StringBuilder();
        for (Order stop : cancelled) {
            long shares = Holding.whole(Holding.unfilled(stop));
            TradeOrder again = desk.placeStop(stop.symbol(), shares, stop.stopPrice());
            out.append(again.status() == Status.ACCEPTED ? " Your stop at " + TradingService.usd(stop.stopPrice())
                    + " was put back on " + shares + " shares." : noStop(shares, again));
        }
        return out.toString();
    }

    static String noStop(long shares, TradeOrder failedStop) {
        return " WARNING: " + shares + " shares have NO STOP. " + failedStop.message();
    }

    private static boolean samePrice(BigDecimal a, BigDecimal b) {
        return a == null || b == null ? a == b : a.compareTo(b) == 0;
    }
}
