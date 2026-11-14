package com.lhakpa.stock_analyzer11102026.provider.alpaca;

import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AlpacaMarketDataProviderTest {

    static final String BASE = "https://data.example";
    static final LocalDate FROM = LocalDate.of(2026, 11, 2);
    static final LocalDate TO = LocalDate.of(2026, 11, 10);

    MockRestServiceServer server;
    AlpacaMarketDataProvider provider;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(false).build();
        ResilientExecutor ex = new ResilientExecutor("Alpaca", 2, Duration.ZERO, Duration.ZERO, ms -> { }, System::nanoTime);
        provider = new AlpacaMarketDataProvider(builder.build(), BASE, "key", "secret", "iex", ex,
                Clock.fixed(Instant.parse("2026-11-10T21:00:00Z"), ZoneOffset.UTC));
    }

    static String bar(String t, double c) {
        return "{\"t\":\"" + t + "\",\"o\":" + c + ",\"h\":" + (c + 1) + ",\"l\":" + (c - 1) + ",\"c\":" + c + ",\"v\":1000}";
    }

    @Test
    void fetchesAdjustedBarsFollowingPagination() {
        server.expect(requestTo(org.hamcrest.Matchers.startsWith(BASE + "/v2/stocks/AAPL/bars")))
                .andExpect(queryParam("adjustment", "all"))
                .andExpect(queryParam("timeframe", "1Day"))
                .andExpect(header("APCA-API-KEY-ID", "key"))
                .andRespond(withSuccess("{\"bars\":[" + bar("2026-11-02T05:00:00Z", 100) + "],\"next_page_token\":\"p2\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(org.hamcrest.Matchers.containsString("page_token=p2")))
                .andRespond(withSuccess("{\"bars\":[" + bar("2026-11-03T05:00:00Z", 101) + "],\"next_page_token\":null}",
                        MediaType.APPLICATION_JSON));

        PriceSeries s = provider.dailyBars("AAPL", FROM, TO);

        assertThat(s.size()).isEqualTo(2);
        assertThat(s.bars().get(0).date()).isEqualTo(LocalDate.of(2026, 11, 2));
        assertThat(s.last().close()).isEqualTo(101.0);
        assertThat(s.source().synthetic()).isFalse();
        assertThat(s.source().asOf()).isEqualTo(LocalDate.of(2026, 11, 3));
        server.verify();
    }

    @Test
    void emptyResultMeansUnknownTicker() {
        server.expect(requestTo(org.hamcrest.Matchers.startsWith(BASE)))
                .andRespond(withSuccess("{\"bars\":null,\"next_page_token\":null}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> provider.dailyBars("ZZZZ", FROM, TO)).isInstanceOf(TickerNotFoundException.class);
    }

    @Test
    void unprocessableSymbolMeansUnknownTicker() {
        server.expect(requestTo(org.hamcrest.Matchers.startsWith(BASE)))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT).body("{\"message\":\"invalid symbol\"}"));
        assertThatThrownBy(() -> provider.dailyBars("ZZZZ", FROM, TO)).isInstanceOf(TickerNotFoundException.class);
    }

    @Test
    void repeatedServerErrorsBecomeProviderUnavailableWithoutFabricatedData() {
        server.expect(ExpectedCount.times(2), requestTo(org.hamcrest.Matchers.startsWith(BASE)))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> provider.dailyBars("AAPL", FROM, TO)).isInstanceOf(ProviderUnavailableException.class);
        server.verify();
    }

    @Test
    void missingCredentialsFailFast() {
        AlpacaMarketDataProvider noKeys = new AlpacaMarketDataProvider(RestClient.create(), BASE, "", "", "iex",
                new ResilientExecutor("Alpaca", 1, Duration.ZERO, Duration.ZERO, ms -> { }, System::nanoTime),
                Clock.systemUTC());
        assertThatThrownBy(() -> noKeys.dailyBars("AAPL", FROM, TO))
                .isInstanceOf(ProviderUnavailableException.class).hasMessageContaining("ALPACA_API_KEY");
    }
}
