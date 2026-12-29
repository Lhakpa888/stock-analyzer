package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.config.DataProperties;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import com.lhakpa.stock_analyzer11102026.provider.support.TransientProviderException;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Alpaca's trading API for one account. Reads are retried; {@link #submit} sends an order exactly once and says
 * whether Alpaca refused it or the outcome is unknown.
 */
public class AlpacaTradingClient {

    /** Alpaca refused the order; the message is Alpaca's own reason. */
    static class OrderRejectedException extends RuntimeException {
        OrderRejectedException(String reason) {
            super(reason);
        }
    }

    /** No clear answer (timeout, dropped connection, 5xx): the order may or may not exist at Alpaca. */
    static class OrderUnknownException extends RuntimeException {
        OrderUnknownException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    record Keys(String id, String secret) {
        @Override
        public String toString() {
            return "Keys[hidden]";
        }
    }

    record Account(BigDecimal cash, BigDecimal nonMarginableBuyingPower) {
    }

    record MarketClock(boolean open, Instant now, Instant nextOpen, Instant nextClose) {
    }

    record Quote(BigDecimal price, Instant time) {
    }

    record Position(String symbol, String assetClass, BigDecimal qty, BigDecimal qtyAvailable, BigDecimal avgEntryPrice,
                    BigDecimal currentPrice, BigDecimal marketValue, BigDecimal unrealizedPnl) {
    }

    record Order(String id, String clientOrderId, String symbol, String assetClass, String side, String type,
                 String orderClass, String positionIntent, String status, BigDecimal qty, BigDecimal filledQty,
                 BigDecimal filledAvgPrice, BigDecimal limitPrice, BigDecimal stopPrice, Instant submittedAt,
                 Instant expiresAt, List<Order> legs) {

        private static final Set<String> FINISHED = Set.of("filled", "canceled", "expired", "rejected", "replaced");

        boolean finished() {
            return FINISHED.contains(status);
        }
    }

    private final RestClient client;
    private final String tradingUrl;
    private final String dataUrl;
    private final Keys tradeKeys;
    private final Keys dataKeys;
    private final String feed;
    private final ResilientExecutor reads;
    private final JsonMapper mapper = JsonMapper.builder().build();

    AlpacaTradingClient(ClientHttpRequestFactory http, String tradingUrl, String dataUrl, Keys tradeKeys, Keys dataKeys,
                        String feed, long readBackoffMillis) {
        this.client = RestClient.builder().requestFactory(http).build();
        this.tradingUrl = tradingUrl;
        this.dataUrl = dataUrl;
        this.tradeKeys = tradeKeys;
        this.dataKeys = dataKeys;
        this.feed = feed;
        // its own executor, so a running scan's rate limit never delays a sell
        this.reads = ResilientExecutor.standard("Alpaca", 3, Duration.ofMillis(readBackoffMillis), Duration.ZERO);
    }

    /** The account follows TRADING_MODE only. ALPACA_TRADING_BASE_URL is deliberately not used here. */
    static AlpacaTradingClient forMode(TradingProperties trading, DataProperties data, ClientHttpRequestFactory http) {
        Keys dataKeys = new Keys(data.getAlpaca().getKeyId(), data.getAlpaca().getSecret());
        Keys tradeKeys = trading.getMode() == TradingMode.REAL
                ? new Keys(trading.getLiveKeyId(), trading.getLiveSecret()) : dataKeys;
        return new AlpacaTradingClient(http, trading.getMode().url(), data.getAlpaca().getBaseUrl(), tradeKeys, dataKeys,
                data.getAlpaca().getFeed(), data.getHttp().getBackoffMillis());
    }

    /**
     * Java's newer HTTP client, which never sends a POST again by itself. The older HttpURLConnection does when a
     * connection drops before the reply, unless the body is streamed; orders should not depend on that detail.
     */
    static ClientHttpRequestFactory http(Duration connectTimeout, Duration readTimeout) {
        var http = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout).build());
        http.setReadTimeout(readTimeout);
        return http;
    }

    // ── orders ───────────────────────────────────────────────────────────────

    /** Sends one order, once. */
    Order submit(Map<String, Object> order) {
        String reply;
        try {
            reply = client.post().uri(tradingUrl + "/v2/orders").headers(h -> addKeys(h, tradeKeys))
                    .contentType(MediaType.APPLICATION_JSON).body(mapper.writeValueAsString(order))
                    .retrieve().body(String.class);
        } catch (RestClientResponseException e) {
            int code = e.getStatusCode().value();
            if (code >= 400 && code < 500 && code != 408) {
                throw new OrderRejectedException(reason(e));
            }
            throw new OrderUnknownException("Alpaca answered with an error (" + reason(e) + ")", e);
        } catch (RuntimeException e) {
            throw new OrderUnknownException("Alpaca did not answer", e);
        }
        try {
            return order(mapper.readTree(reply));
        } catch (RuntimeException e) {
            throw new OrderUnknownException("Alpaca's answer could not be read", e);
        }
    }

    /**
     * Asks Alpaca to cancel. A normal return does not prove anything was cancelled: Alpaca also accepts a cancel for
     * an order that is already cancelled, and refuses one that has filled. Read the order to find out.
     */
    void cancel(String orderId) {
        reads.call(() -> {
            try {
                return client.delete().uri(tradingUrl + "/v2/orders/{id}", orderId)
                        .headers(h -> addKeys(h, tradeKeys)).retrieve().toBodilessEntity();
            } catch (RestClientResponseException e) {
                int code = e.getStatusCode().value();
                if (code == 404 || code == 422) {
                    return null;
                }
                throw readFailure(e);
            } catch (ResourceAccessException e) {
                throw new TransientProviderException("no answer", e);
            }
        });
    }

    // ── reads ────────────────────────────────────────────────────────────────

    Account account() {
        JsonNode n = required("/v2/account");
        return new Account(requiredDecimal(n, "cash"), requiredDecimal(n, "non_marginable_buying_power"));
    }

    MarketClock clock() {
        JsonNode n = required("/v2/clock");
        return new MarketClock(n.path("is_open").asBoolean(false), instant(n, "timestamp"), instant(n, "next_open"),
                instant(n, "next_close"));
    }

    List<Position> positions() {
        List<Position> out = new ArrayList<>();
        required("/v2/positions").forEach(p -> out.add(position(p)));
        return List.copyOf(out);
    }

    Optional<Position> position(String symbol) {
        return trading("/v2/positions/{symbol}", symbol).map(AlpacaTradingClient::position);
    }

    List<Order> openOrders() {
        return orders("/v2/orders?status=open&nested=true&limit=500");
    }

    /** Newest first. */
    List<Order> recentOrders() {
        return orders("/v2/orders?status=all&nested=true&limit=50&direction=desc");
    }

    Optional<Order> order(String id) {
        return trading("/v2/orders/{id}?nested=true", id).map(AlpacaTradingClient::order);
    }

    Optional<Order> findByClientId(String clientOrderId) {
        return trading("/v2/orders:by_client_order_id?client_order_id={id}", clientOrderId)
                .map(AlpacaTradingClient::order);
    }

    boolean isTradableStock(String symbol) {
        return trading("/v2/assets/{symbol}", symbol).filter(a -> a.path("tradable").asBoolean(false)
                && "active".equals(text(a, "status")) && "us_equity".equals(text(a, "class"))).isPresent();
    }

    String feed() {
        return feed;
    }

    /** The latest trade and when it happened. */
    Optional<Quote> quote(String symbol) {
        return get(dataUrl, dataKeys, "/v2/stocks/snapshots?symbols={symbol}&feed={feed}", symbol, feed)
                .map(n -> n.path(symbol).path("latestTrade"))
                .filter(t -> decimal(t, "p") != null && instant(t, "t") != null)
                .map(t -> new Quote(decimal(t, "p"), instant(t, "t")));
    }

    // ── plumbing ─────────────────────────────────────────────────────────────

    private List<Order> orders(String path) {
        List<Order> out = new ArrayList<>();
        required(path).forEach(o -> out.add(order(o)));
        return List.copyOf(out);
    }

    private JsonNode required(String path) {
        return trading(path).orElseThrow(() -> new ProviderUnavailableException("Alpaca has no " + path));
    }

    private Optional<JsonNode> trading(String path, Object... vars) {
        return get(tradingUrl, tradeKeys, path, vars);
    }

    /** Empty when Alpaca answers 404. */
    private Optional<JsonNode> get(String base, Keys keys, String path, Object... vars) {
        return reads.call(() -> {
            try {
                String body = client.get().uri(base + path, vars).headers(h -> addKeys(h, keys))
                        .retrieve().body(String.class);
                return Optional.of(mapper.readTree(body == null ? "" : body));
            } catch (RestClientResponseException e) {
                if (e.getStatusCode().value() == 404) {
                    return Optional.empty();
                }
                throw readFailure(e);
            } catch (ResourceAccessException e) {
                throw new TransientProviderException("no answer", e);
            } catch (JacksonException e) {
                throw new ProviderUnavailableException("Alpaca's answer could not be read", e);
            }
        });
    }

    private RuntimeException readFailure(RestClientResponseException e) {
        int code = e.getStatusCode().value();
        if (code == 429 || code >= 500) {
            return new TransientProviderException(reason(e), e);
        }
        String hint = code == 401 || code == 403 ? ". Check the API keys for this trading mode in secret.env." : "";
        return new ProviderUnavailableException("Alpaca refused the request: " + reason(e) + hint, e);
    }

    /** Alpaca's own message when there is one. */
    private String reason(RestClientResponseException e) {
        String body = e.getResponseBodyAsString();
        try {
            String message = text(mapper.readTree(body), "message");
            if (message != null) {
                return message;
            }
        } catch (JacksonException notJson) {
            // fall through to the raw text
        }
        return ("HTTP " + e.getStatusCode().value() + ": " + (body.length() > 200 ? body.substring(0, 200) : body)).strip();
    }

    private static void addKeys(org.springframework.http.HttpHeaders headers, Keys keys) {
        headers.set("APCA-API-KEY-ID", keys.id());
        headers.set("APCA-API-SECRET-KEY", keys.secret());
    }

    private static Position position(JsonNode n) {
        return new Position(text(n, "symbol"), text(n, "asset_class"), zeroIfMissing(n, "qty"),
                zeroIfMissing(n, "qty_available"), decimal(n, "avg_entry_price"), decimal(n, "current_price"),
                decimal(n, "market_value"), decimal(n, "unrealized_pl"));
    }

    private static Order order(JsonNode n) {
        List<Order> legs = new ArrayList<>();
        n.path("legs").forEach(l -> legs.add(order(l)));
        if (text(n, "id") == null || text(n, "status") == null) {
            throw new IllegalStateException("not an order");
        }
        return new Order(text(n, "id"), text(n, "client_order_id"), text(n, "symbol"), text(n, "asset_class"),
                text(n, "side"), text(n, "type"), text(n, "order_class"), text(n, "position_intent"), text(n, "status"),
                zeroIfMissing(n, "qty"), zeroIfMissing(n, "filled_qty"), decimal(n, "filled_avg_price"),
                decimal(n, "limit_price"), decimal(n, "stop_price"), instant(n, "submitted_at"),
                instant(n, "expires_at"), List.copyOf(legs));
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        String s = v.isNull() || v.isMissingNode() ? "" : v.asString("");
        return s.isBlank() ? null : s;
    }

    private static BigDecimal decimal(JsonNode n, String field) {
        String s = text(n, field);
        return s == null ? null : new BigDecimal(s);
    }

    private static BigDecimal zeroIfMissing(JsonNode n, String field) {
        BigDecimal v = decimal(n, field);
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal requiredDecimal(JsonNode n, String field) {
        BigDecimal v = decimal(n, field);
        if (v == null) {
            throw new ProviderUnavailableException("Alpaca's account answer has no " + field);
        }
        return v;
    }

    private static Instant instant(JsonNode n, String field) {
        String s = text(n, field);
        return s == null ? null : OffsetDateTime.parse(s).toInstant();
    }
}
