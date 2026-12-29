package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.config.DataProperties;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.OrderRejectedException;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.OrderUnknownException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AlpacaTradingClientTest {

    static final Map<String, Object> SELL = Map.of("symbol", "F", "qty", "1", "side", "sell", "type", "market",
            "time_in_force", "day", "client_order_id", "id-1");

    FakeAlpaca alpaca;
    AlpacaTradingClient client;

    @BeforeEach
    void setUp() throws Exception {
        alpaca = new FakeAlpaca();
        client = clientFor(alpaca);
    }

    @AfterEach
    void tearDown() {
        alpaca.close();
    }

    static AlpacaTradingClient clientFor(FakeAlpaca alpaca) {
        return new AlpacaTradingClient(AlpacaTradingClient.http(Duration.ofMillis(300), Duration.ofMillis(300)),
                alpaca.url(), alpaca.url(), new AlpacaTradingClient.Keys("trade-key", "trade-secret"),
                new AlpacaTradingClient.Keys("data-key", "data-secret"), "iex", 0);
    }

    // ── which account is used ────────────────────────────────────────────────

    /** Calls everything the client can do and returns the URLs and key IDs that went out. */
    static List<String> everyRequest(TradingMode mode) {
        DataProperties data = new DataProperties();
        data.getAlpaca().setKeyId("practice-key");
        data.getAlpaca().setSecret("practice-secret");
        data.getAlpaca().setTradingBaseUrl("https://api.alpaca.markets"); // what secret.env.example suggests for live data keys
        TradingProperties trading = new TradingProperties();
        trading.setMode(mode);
        trading.setLiveKeyId("live-key");
        trading.setLiveSecret("live-secret");
        List<String> sent = new ArrayList<>();
        ClientHttpRequestFactory recorder = (uri, method) -> new MockClientHttpRequest(method, uri) {
            @Override
            protected org.springframework.http.client.ClientHttpResponse executeInternal() {
                sent.add(uri.getHost() + " " + getHeaders().getFirst("APCA-API-KEY-ID"));
                String path = URI.create(uri.toString()).getPath();
                String body = path.equals("/v2/orders") && method.name().equals("GET") || path.equals("/v2/positions")
                        ? "[]" : "{\"timestamp\":\"2026-12-29T10:00:00-05:00\",\"next_open\":\"2026-12-30T09:30:00-05:00\","
                        + "\"next_close\":\"2026-12-29T16:00:00-05:00\",\"cash\":\"1\",\"non_marginable_buying_power\":\"1\","
                        + "\"id\":\"x\",\"status\":\"new\",\"qty\":\"1\"}";
                return new MockClientHttpResponse(body.getBytes(StandardCharsets.UTF_8), HttpStatus.OK);
            }
        };
        AlpacaTradingClient c = AlpacaTradingClient.forMode(trading, data, recorder);
        c.account();
        c.clock();
        c.positions();
        c.position("F");
        c.openOrders();
        c.recentOrders();
        c.order("x");
        c.findByClientId("x");
        c.isTradableStock("F");
        c.submit(SELL);
        c.cancel("x");
        c.quote("F");
        return sent;
    }

    @Test
    void practiceNeverReachesTheLiveAccountEvenWhenTheDataUrlPointsThere() {
        assertThat(everyRequest(TradingMode.PRACTICE)).hasSize(12)
                .allMatch(r -> r.equals("paper-api.alpaca.markets practice-key")
                        || r.equals("data.alpaca.markets practice-key"))
                .filteredOn(r -> r.startsWith("paper-api")).hasSize(11);
    }

    @Test
    void realUsesTheLiveAccountWithTheLiveKeysOnly() {
        assertThat(everyRequest(TradingMode.REAL)).filteredOn(r -> !r.startsWith("data.")).hasSize(11)
                .allMatch(r -> r.equals("api.alpaca.markets live-key"));
    }

    // ── sending orders ───────────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(FakeAlpaca.Fault.class)
    void anUnclearReplyIsReportedAsUnknownAndTheOrderIsSentOnlyOnce(FakeAlpaca.Fault fault) throws Exception {
        alpaca.positions.put("F", 5);
        alpaca.failNext(FakeAlpaca.any(), fault);

        assertThatThrownBy(() -> client.submit(SELL)).isInstanceOf(OrderUnknownException.class);

        Thread.sleep(200); // a resend by the HTTP library would arrive right after the dropped reply
        assertThat(alpaca.orderPosts).hasSize(1);
    }

    @Test
    void aRejectedOrderCarriesAlpacasOwnReason() {
        assertThatThrownBy(() -> client.submit(SELL)).isInstanceOf(OrderRejectedException.class)
                .hasMessage("insufficient qty available for order (requested: 1, available: 0)");

        alpaca.rejectNext(FakeAlpaca.any(), 422, "{\"code\":42210000,\"message\":\"invalid limit_price\"}");
        assertThatThrownBy(() -> client.submit(SELL)).isInstanceOf(OrderRejectedException.class)
                .hasMessage("invalid limit_price");

        alpaca.rejectNext(FakeAlpaca.any(), 429, "too many requests");
        assertThatThrownBy(() -> client.submit(SELL)).isInstanceOf(OrderRejectedException.class)
                .hasMessage("HTTP 429: too many requests");
    }

    @Test
    void anAcceptedOrderIsReturnedWithItsStop() {
        AlpacaTradingClient.Order o = client.submit(Map.of("symbol", "F", "qty", "2", "side", "buy", "type", "limit",
                "limit_price", "12.63", "time_in_force", "gtc", "order_class", "oto",
                "stop_loss", Map.of("stop_price", "11.25"), "client_order_id", "id-2"));

        assertThat(o.clientOrderId()).isEqualTo("id-2");
        assertThat(o.limitPrice()).isEqualByComparingTo("12.63");
        assertThat(o.legs()).singleElement().satisfies(leg -> {
            assertThat(leg.status()).isEqualTo("held");
            assertThat(leg.stopPrice()).isEqualByComparingTo("11.25");
            assertThat(leg.expiresAt()).isEqualTo(Instant.parse("2027-03-29T20:00:00Z"));
        });
    }

    // ── reads ────────────────────────────────────────────────────────────────

    @Test
    void readsAreRetriedAndMissingThingsAreEmpty() {
        alpaca.failNextReads = 2;
        assertThat(client.account().cash()).isEqualByComparingTo("100000");
        assertThat(client.position("F")).isEmpty();
        assertThat(client.findByClientId("nope")).isEmpty();
        assertThat(client.order("nope")).isEmpty();
        assertThat(client.isTradableStock("NOPE")).isFalse();
        assertThat(client.quote("NOPE")).isEmpty();
    }

    @Test
    void quoteUsesTheDataKeysAndCarriesTheTradeTime() {
        alpaca.lastPrices.put("F", "12.505");
        assertThat(client.quote("F")).hasValueSatisfying(q -> {
            assertThat(q.price()).isEqualByComparingTo("12.505");
            assertThat(q.time()).isEqualTo(Instant.parse("2026-12-29T14:59:30Z"));
        });
        assertThat(alpaca.keysSeen).containsExactly("data-key");
    }

    @Test
    void aFailedReadExplainsItselfWithoutShowingKeys() {
        alpaca.failNextReads = 50;
        assertThatThrownBy(client::account).isInstanceOf(ProviderUnavailableException.class)
                .hasMessageContaining("service unavailable")
                .hasMessageNotContaining("trade-key").hasMessageNotContaining("trade-secret");
    }
}
