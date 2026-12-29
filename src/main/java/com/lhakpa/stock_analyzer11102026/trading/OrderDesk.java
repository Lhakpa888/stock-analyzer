package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.Order;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.OrderRejectedException;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.OrderUnknownException;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Kind;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Status;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/** Sends saved orders to Alpaca once each and records what happened. */
class OrderDesk {

    /** Alpaca's 422 for a repeated ID. The first copy did arrive, so the order must be looked up, not called refused. */
    private static final String DUPLICATE_ID = "client_order_id must be unique";
    private static final int LOOKUP_TRIES = 10;
    private static final int WAIT_TRIES = 20;
    /** Longest wait, in poll intervals, however slowly Alpaca answers. */
    private static final int GIVE_UP_AFTER = 60;

    private final TradingProperties settings;
    private final AlpacaTradingClient client;
    private final TradeOrderStore store;
    private final Clock clock;
    private final Duration poll;

    OrderDesk(TradingProperties settings, AlpacaTradingClient client, TradeOrderStore store, Clock clock,
              Duration poll) {
        this.settings = settings;
        this.client = client;
        this.store = store;
        this.clock = clock;
        this.poll = poll;
    }

    TradeOrder sendBuy(TradeOrder o) {
        Map<String, Object> body = body(o, "buy", "limit", "gtc");
        body.put("limit_price", plain(o.price()));
        body.put("order_class", "oto");
        body.put("stop_loss", Map.of("stop_price", plain(o.stopPrice())));
        return send(o, body);
    }

    /** A market sell for today's regular session. */
    TradeOrder sendSell(TradeOrder o) {
        return send(o, body(o, "sell", "market", "day"));
    }

    /** A stop-loss that stays at Alpaca until it triggers, is cancelled or expires after 90 days. */
    TradeOrder sendStop(TradeOrder o) {
        Map<String, Object> body = body(o, "sell", "stop", "gtc");
        body.put("stop_price", plain(o.stopPrice()));
        TradeOrder sent = send(o, body);
        return sent.status() == Status.ACCEPTED ? confirmStop(sent) : sent;
    }

    /** Alpaca can accept an order and refuse it a moment later; only a working stop protects anything. */
    TradeOrder confirmStop(TradeOrder sent) {
        Optional<Order> settled = poll(sent.alpacaOrderId(), s -> !"pending_new".equals(s.status()));
        return settled.filter(s -> s.finished() && !"filled".equals(s.status()))
                .map(s -> finish(sent, Status.REJECTED, "Alpaca ended the stop (" + s.status() + ")."))
                .orElse(sent);
    }

    /** Saves and sends a stop as part of an order the user just placed or cancelled. */
    TradeOrder placeStop(String symbol, long shares, BigDecimal stopPrice) {
        TradeOrder o = store.insert(settings.getMode(), Kind.STOP, symbol, shares, null, stopPrice, clock.instant());
        store.claim(o.id(), clock.instant());
        return sendStop(o);
    }

    Holding holding(String symbol) {
        return Holding.of(symbol, client.position(symbol).orElse(null), client.openOrders());
    }

    /** Cancels an order and returns how it ended, or empty when Alpaca did not confirm that it ended. */
    Optional<Order> cancel(Order o) {
        try {
            client.cancel(o.id());
        } catch (ProviderUnavailableException e) {
            // the cancel may still have arrived; the order's own status decides
        }
        return awaitFinished(o.id());
    }

    Optional<Order> awaitFinished(String alpacaOrderId) {
        return poll(alpacaOrderId, Order::finished);
    }

    private Optional<Order> poll(String alpacaOrderId, Predicate<Order> done) {
        long deadline = deadline();
        for (int i = 0; i < WAIT_TRIES && System.nanoTime() < deadline; i++) {
            if (i > 0) {
                pause();
            }
            try {
                Optional<Order> o = client.order(alpacaOrderId).filter(done);
                if (o.isPresent()) {
                    return o;
                }
            } catch (ProviderUnavailableException e) {
                // keep asking until the tries run out
            }
        }
        return Optional.empty();
    }

    TradeOrder finish(TradeOrder o, Status status, String message) {
        return store.finish(o.id(), status, null, message, clock.instant());
    }

    /** Never throws and never sends twice: after an unclear answer it only asks Alpaca whether the order exists. */
    private TradeOrder send(TradeOrder o, Map<String, Object> body) {
        String unclear;
        try {
            return accepted(o, client.submit(body));
        } catch (OrderRejectedException e) {
            if (!e.getMessage().contains(DUPLICATE_ID)) {
                return finish(o, Status.REJECTED, "Alpaca refused the order: " + e.getMessage());
            }
            unclear = "Alpaca already has an order with this ID";
        } catch (OrderUnknownException e) {
            unclear = e.getMessage();
        }
        long deadline = deadline();
        for (int i = 0; i < LOOKUP_TRIES && System.nanoTime() < deadline; i++) {
            pause();
            Optional<Order> found = lookup(o);
            if (found.isPresent()) {
                return accepted(o, found.get());
            }
        }
        return finish(o, Status.UNKNOWN, unclear + ", so this order may or may not have been placed.");
    }

    TradeOrder accepted(TradeOrder o, Order atAlpaca) {
        return store.finish(o.id(), Status.ACCEPTED, atAlpaca.id(), null, clock.instant());
    }

    private Optional<Order> lookup(TradeOrder o) {
        try {
            return client.findByClientId(o.clientOrderId());
        } catch (ProviderUnavailableException e) {
            return Optional.empty();
        }
    }

    private long deadline() {
        return System.nanoTime() + poll.multipliedBy(GIVE_UP_AFTER).toNanos();
    }

    private void pause() {
        try {
            Thread.sleep(poll);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Map<String, Object> body(TradeOrder o, String side, String type, String timeInForce) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("symbol", o.symbol());
        body.put("qty", Long.toString(o.shares()));
        body.put("side", side);
        body.put("type", type);
        body.put("time_in_force", timeInForce);
        body.put("client_order_id", o.clientOrderId());
        return body;
    }

    private static String plain(BigDecimal price) {
        return price.stripTrailingZeros().toPlainString();
    }
}
