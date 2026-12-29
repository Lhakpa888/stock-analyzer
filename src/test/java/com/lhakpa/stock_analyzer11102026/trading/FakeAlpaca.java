package com.lhakpa.stock_analyzer11102026.trading;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Predicate;

/**
 * A local stand-in for Alpaca's trading and data APIs. Order states and error bodies copy what the practice account
 * returned on 2026-12-29: a stop stays "held" until its buy fills completely, held shares cannot be sold, a reused
 * client_order_id is a 422, and cancelling a cancelled order still returns 204.
 */
class FakeAlpaca implements AutoCloseable {

    /** What goes wrong with the next order request that matches. */
    enum Fault { TIMEOUT_AFTER_ACCEPT, DROP_AFTER_ACCEPT, SERVER_ERROR_AFTER_ACCEPT, SERVER_ERROR_NOT_ACCEPTED }

    static class Order {
        String id, clientId, symbol, side, type, orderClass = "", tif, status;
        String limitPrice, stopPrice, positionIntent;
        int qty, filled;
        Order parent;
        final List<Order> legs = new ArrayList<>();

        boolean open() {
            return List.of("new", "pending_new", "accepted", "partially_filled", "held", "pending_cancel")
                    .contains(status);
        }
    }

    private record Rejection(Predicate<JsonNode> when, int status, String body) {
    }

    private record PlannedFault(Predicate<JsonNode> when, Fault fault) {
    }

    final List<String> requests = new CopyOnWriteArrayList<>();
    final List<JsonNode> orderPosts = new CopyOnWriteArrayList<>();
    final List<String> keysSeen = new CopyOnWriteArrayList<>();
    final Map<String, Order> orders = new LinkedHashMap<>();
    final Map<String, Integer> positions = new LinkedHashMap<>();
    final Map<String, String> lastPrices = new LinkedHashMap<>();
    private final Deque<Rejection> rejections = new ArrayDeque<>();
    private final Deque<PlannedFault> faults = new ArrayDeque<>();
    String cash = "100000";
    String nonMarginableBuyingPower = "100000";
    boolean marketOpen = true;
    Instant now = Instant.parse("2026-12-29T15:00:00Z");
    Instant nextClose = Instant.parse("2026-12-29T21:00:00Z");
    Instant tradeTime = Instant.parse("2026-12-29T14:59:30Z");
    String assetClass = "us_equity";
    /** When false, a cancel request is accepted but the order never leaves pending_cancel. */
    boolean cancelsComplete = true;
    boolean marketSellsFill = true;
    /** Runs once, just before the next cancel is handled: something else happening at the same moment. */
    Runnable beforeNextCancel;
    /** Runs after each completed cancel. */
    java.util.function.Consumer<Order> afterCancel = o -> { };
    /** Runs when a market sell is accepted but not filled at once. */
    java.util.function.Consumer<Order> onAcceptedMarketSell = o -> { };
    /** Lookups by client ID fail with 500 while true. */
    boolean lookupsFail;
    /** Lookups by client ID never answer in time while true. */
    volatile boolean lookupsHang;
    int failNextReads;
    /** Reading one position fails while true. */
    boolean positionReadsFail;
    private int seq;

    private final HttpServer server;
    private final JsonMapper mapper = JsonMapper.builder().build();

    FakeAlpaca() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-alpaca");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/", this::handle);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    // ── what a test sets up ──────────────────────────────────────────────────

    void rejectNext(Predicate<JsonNode> when, int status, String body) {
        rejections.add(new Rejection(when, status, body));
    }

    void failNext(Predicate<JsonNode> when, Fault fault) {
        faults.add(new PlannedFault(when, fault));
    }

    static Predicate<JsonNode> any() {
        return b -> true;
    }

    static Predicate<JsonNode> marketSell() {
        return b -> "sell".equals(b.path("side").asString("")) && "market".equals(b.path("type").asString(""));
    }

    static Predicate<JsonNode> stopSell() {
        return b -> "sell".equals(b.path("side").asString("")) && "stop".equals(b.path("type").asString(""));
    }

    /** A position with a working stop on all of it, or no stop when {@code stopPrice} is null. */
    Order hold(String symbol, int qty, String stopPrice) {
        positions.merge(symbol, qty, Integer::sum);
        return stopPrice == null ? null : add(symbol, "sell", "stop", qty, null, stopPrice, "", "new");
    }

    Order add(String symbol, String side, String type, int qty, String limit, String stop, String orderClass,
              String status) {
        Order o = new Order();
        o.id = "alp-" + (++seq);
        o.clientId = "outside-" + seq;
        o.symbol = symbol;
        o.side = side;
        o.type = type;
        o.qty = qty;
        o.limitPrice = limit;
        o.stopPrice = stop;
        o.orderClass = orderClass;
        o.tif = "gtc";
        o.status = status;
        orders.put(o.id, o);
        return o;
    }

    /** Fills part or all of a buy; its stop starts working only when the buy is completely filled. */
    synchronized void fillBuy(Order buy, int qty) {
        buy.filled += qty;
        positions.merge(buy.symbol, qty, Integer::sum);
        buy.status = buy.filled >= buy.qty ? "filled" : "partially_filled";
        if (buy.filled >= buy.qty) {
            buy.legs.forEach(l -> l.status = "new");
        }
    }

    /** Fills an open sell order, such as a stop that was just triggered. */
    synchronized void fillSell(Order sell) {
        int qty = sell.qty - sell.filled;
        sell.filled = sell.qty;
        sell.status = "filled";
        positions.merge(sell.symbol, -qty, Integer::sum);
        positions.values().removeIf(q -> q == 0);
    }

    // ── what a test checks ───────────────────────────────────────────────────

    synchronized List<Order> open(String symbol, String side) {
        return orders.values().stream().filter(o -> o.open() && o.symbol.equals(symbol) && o.side.equals(side)).toList();
    }

    synchronized Order only(String symbol, String side) {
        List<Order> found = open(symbol, side);
        if (found.size() != 1) {
            throw new AssertionError("expected one open " + side + " of " + symbol + " but found " + found.size());
        }
        return found.get(0);
    }

    /** Shares covered by a working stop: "held" does not count. */
    synchronized int protectedShares(String symbol) {
        return orders.values().stream().filter(o -> o.symbol.equals(symbol) && o.type.equals("stop")
                && o.side.equals("sell") && o.status.equals("new")).mapToInt(o -> o.qty).sum();
    }

    // ── HTTP ─────────────────────────────────────────────────────────────────

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            String path = x.getRequestURI().getPath();
            requests.add(x.getRequestMethod() + " " + path);
            keysSeen.add(x.getRequestHeaders().getFirst("APCA-API-KEY-ID"));
            Map<String, String> query = query(x.getRequestURI().getRawQuery());
            String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (lookupsHang && path.contains("by_client_order_id")) {
                sleep(900);
                return;
            }
            switch (x.getRequestMethod()) {
                case "POST" -> post(x, body);
                case "DELETE" -> cancel(x, path.substring(path.lastIndexOf('/') + 1));
                default -> read(x, path, query);
            }
        }
    }

    private void post(HttpExchange x, String body) throws IOException {
        JsonNode b = mapper.readTree(body);
        orderPosts.add(b);
        Rejection r = rejections.peek();
        if (r != null && r.when().test(b)) {
            rejections.poll();
            reply(x, r.status(), r.body());
            return;
        }
        PlannedFault f = faults.peek();
        Fault fault = f != null && f.when().test(b) ? faults.poll().fault() : null;
        if (fault == Fault.SERVER_ERROR_NOT_ACCEPTED) {
            reply(x, 500, "{\"message\":\"internal server error occurred\"}");
            return;
        }
        String problem;
        Order o = null;
        synchronized (this) {
            problem = problem(b);
            if (problem == null) {
                o = accept(b);
            }
        }
        if (problem != null) {
            reply(x, problem.contains("must be unique") ? 422 : 403, problem);
        } else if (fault == Fault.DROP_AFTER_ACCEPT) {
            x.close();
        } else if (fault == Fault.TIMEOUT_AFTER_ACCEPT) {
            sleep(900);
        } else if (fault == Fault.SERVER_ERROR_AFTER_ACCEPT) {
            reply(x, 504, "{\"message\":\"gateway timeout\"}");
        } else {
            reply(x, 200, json(o, true));
        }
    }

    private String problem(JsonNode b) {
        String symbol = b.path("symbol").asString("");
        if (orders.values().stream().anyMatch(o -> o.clientId.equals(b.path("client_order_id").asString("")))) {
            return "{\"code\":40010001,\"message\":\"client_order_id must be unique\"}";
        }
        if ("sell".equals(b.path("side").asString(""))) {
            int qty = Integer.parseInt(b.path("qty").asString("0"));
            int available = available(symbol);
            if (qty > available) {
                return "{\"available\":\"" + available + "\",\"code\":40310000,\"message\":\"insufficient qty available "
                        + "for order (requested: " + qty + ", available: " + available + ")\",\"symbol\":\"" + symbol + "\"}";
            }
            // the published wash trade table: a plain open buy blocks market and stop sells; buy-plus-stop is exempt
            if (orders.values().stream().anyMatch(o -> o.open() && o.symbol.equals(symbol) && o.side.equals("buy")
                    && o.orderClass.isEmpty())) {
                return "{\"code\":40310000,\"message\":\"potential wash trade detected. use complex orders\"}";
            }
        }
        return null;
    }

    private Order accept(JsonNode b) {
        Order o = add(b.path("symbol").asString(""), b.path("side").asString(""), b.path("type").asString(""),
                Integer.parseInt(b.path("qty").asString("0")), text(b, "limit_price"), text(b, "stop_price"),
                b.path("order_class").asString(""), "new");
        o.clientId = b.path("client_order_id").asString("");
        o.tif = b.path("time_in_force").asString("");
        if (b.has("stop_loss")) {
            Order leg = add(o.symbol, "sell", "stop", o.qty, null, text(b.path("stop_loss"), "stop_price"), "oto", "held");
            leg.parent = o;
            o.legs.add(leg);
        }
        if (o.side.equals("sell") && o.type.equals("market")) {
            if (marketSellsFill) {
                fillSell(o);
            } else {
                onAcceptedMarketSell.accept(o);
            }
        }
        return o;
    }

    private void cancel(HttpExchange x, String id) throws IOException {
        Runnable first = beforeNextCancel;
        beforeNextCancel = null;
        if (first != null) {
            first.run();
        }
        synchronized (this) {
            Order o = orders.get(id);
            if (o == null) {
                reply(x, 404, "{\"code\":40410000,\"message\":\"order not found for " + id + "\"}");
                return;
            }
            if (o.status.equals("filled")) {
                reply(x, 422, "{\"code\":42210000,\"message\":\"order is already in \\\"filled\\\" state\"}");
                return;
            }
            if (o.open()) {
                o.status = cancelsComplete ? "canceled" : "pending_cancel";
                if (cancelsComplete) {
                    o.legs.forEach(l -> l.status = "canceled");
                    afterCancel.accept(o);
                }
            }
        }
        x.sendResponseHeaders(204, -1);
    }

    private synchronized void read(HttpExchange x, String path, Map<String, String> query) throws IOException {
        if (failNextReads > 0 || positionReadsFail && path.startsWith("/v2/positions/")) {
            failNextReads--;
            reply(x, 503, "{\"message\":\"service unavailable\"}");
            return;
        }
        if (path.equals("/v2/account")) {
            reply(x, 200, "{\"status\":\"ACTIVE\",\"cash\":\"" + cash + "\",\"buying_power\":\"400000\","
                    + "\"non_marginable_buying_power\":\"" + nonMarginableBuyingPower + "\"}");
        } else if (path.equals("/v2/clock")) {
            reply(x, 200, "{\"timestamp\":\"" + now + "\",\"is_open\":" + marketOpen + ",\"next_open\":"
                    + "\"2026-12-30T09:30:00-05:00\",\"next_close\":\"" + nextClose + "\"}");
        } else if (path.equals("/v2/positions")) {
            reply(x, 200, "[" + String.join(",", positions.keySet().stream().map(this::position).toList()) + "]");
        } else if (path.startsWith("/v2/positions/")) {
            String symbol = path.substring("/v2/positions/".length());
            reply(x, positions.containsKey(symbol) ? 200 : 404, positions.containsKey(symbol) ? position(symbol)
                    : "{\"code\":40410000,\"message\":\"position does not exist\"}");
        } else if (path.equals("/v2/orders")) {
            boolean openOnly = !"all".equals(query.get("status"));
            List<String> out = new ArrayList<>(orders.values().stream()
                    .filter(o -> !openOnly || o.open())
                    // nested=true: a leg is listed under its parent while the parent is in the same list
                    .filter(o -> o.parent == null || (openOnly && !o.parent.open()))
                    .map(o -> json(o, true)).toList());
            java.util.Collections.reverse(out);
            reply(x, 200, "[" + String.join(",", out) + "]");
        } else if (path.equals("/v2/orders:by_client_order_id")) {
            if (lookupsFail) {
                reply(x, 500, "{\"message\":\"internal server error occurred\"}");
                return;
            }
            String id = query.get("client_order_id");
            var found = orders.values().stream().filter(o -> o.clientId.equals(id)).findFirst();
            reply(x, found.isPresent() ? 200 : 404, found.map(o -> json(o, true))
                    .orElse("{\"code\":40410000,\"message\":\"order not found for " + id + "\"}"));
        } else if (path.startsWith("/v2/orders/")) {
            Order o = orders.get(path.substring("/v2/orders/".length()));
            reply(x, o == null ? 404 : 200, o == null ? "{\"message\":\"order not found\"}" : json(o, true));
        } else if (path.startsWith("/v2/assets/")) {
            String symbol = path.substring("/v2/assets/".length());
            boolean known = lastPrices.containsKey(symbol);
            reply(x, known ? 200 : 404, known ? "{\"symbol\":\"" + symbol + "\",\"class\":\"" + assetClass
                    + "\",\"status\":\"active\",\"tradable\":true}" : "{\"message\":\"asset not found for " + symbol + "\"}");
        } else if (path.equals("/v2/stocks/snapshots")) {
            String symbol = query.get("symbols");
            String price = lastPrices.get(symbol);
            reply(x, 200, price == null ? "{}" : "{\"" + symbol + "\":{\"latestTrade\":{\"p\":" + price + ",\"t\":\""
                    + tradeTime + "\"}}}");
        } else {
            reply(x, 404, "{\"message\":\"unexpected path " + path + "\"}");
        }
    }

    private int available(String symbol) {
        int held = orders.values().stream().filter(o -> o.open() && o.symbol.equals(symbol) && o.side.equals("sell")
                && !o.status.equals("held")).mapToInt(o -> o.qty - o.filled).sum();
        return positions.getOrDefault(symbol, 0) - held;
    }

    private String position(String symbol) {
        int qty = positions.get(symbol);
        String price = lastPrices.getOrDefault(symbol, "10");
        return "{\"symbol\":\"" + symbol + "\",\"asset_class\":\"" + assetClass + "\",\"qty\":\"" + qty
                + "\",\"qty_available\":\"" + available(symbol) + "\",\"avg_entry_price\":\"10\",\"current_price\":\""
                + price + "\",\"market_value\":\"" + new BigDecimal(price).multiply(BigDecimal.valueOf(qty))
                + "\",\"unrealized_pl\":\"0\"}";
    }

    private String json(Order o, boolean withLegs) {
        String legs = !withLegs || o.legs.isEmpty() ? "null"
                : "[" + String.join(",", o.legs.stream().map(l -> json(l, false)).toList()) + "]";
        return "{\"id\":\"" + o.id + "\",\"client_order_id\":\"" + o.clientId + "\",\"symbol\":\"" + o.symbol
                + "\",\"asset_class\":\"us_equity\",\"side\":\"" + o.side + "\",\"type\":\"" + o.type
                + "\",\"position_intent\":" + quoted(o.positionIntent) + ",\"order_class\":\"" + o.orderClass + "\",\"time_in_force\":\"" + o.tif + "\",\"status\":\""
                + o.status + "\",\"qty\":\"" + o.qty + "\",\"filled_qty\":\"" + o.filled + "\",\"filled_avg_price\":"
                + (o.filled > 0 ? "\"10\"" : "null") + ",\"limit_price\":" + quoted(o.limitPrice) + ",\"stop_price\":"
                + quoted(o.stopPrice) + ",\"submitted_at\":\"2026-12-29T14:37:18.123456789Z\",\"expires_at\":"
                + "\"2027-03-29T20:00:00Z\",\"legs\":" + legs + "}";
    }

    private static String quoted(String v) {
        return v == null ? "null" : "\"" + v + "\"";
    }

    private static String text(JsonNode n, String field) {
        return n.has(field) ? n.path(field).asString("") : null;
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw != null) {
            for (String pair : raw.split("&")) {
                String[] kv = pair.split("=", 2);
                out.put(kv[0], kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
            }
        }
        return out;
    }

    private static void reply(HttpExchange x, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", "application/json");
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
