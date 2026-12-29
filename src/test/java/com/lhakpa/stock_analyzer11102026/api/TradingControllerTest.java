package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.trading.TradingAccessGuard;
import com.lhakpa.stock_analyzer11102026.trading.TradingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who may call the trading endpoints. The app has no login, so these checks keep other web pages out. */
class TradingControllerTest {

    record Endpoint(HttpMethod method, String path) {
    }

    static final List<Endpoint> ALL = List.of(new Endpoint(HttpMethod.GET, "/overview"),
            new Endpoint(HttpMethod.POST, "/reviews"), new Endpoint(HttpMethod.POST, "/orders/1/submit"),
            new Endpoint(HttpMethod.POST, "/orders/1/check"), new Endpoint(HttpMethod.POST, "/cancel-buys"));

    TradingService service;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = Mockito.mock(TradingService.class);
        mvc = MockMvcBuilders.standaloneSetup(new TradingController(service, new TradingAccessGuard()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    /** A request the way the browser sends it through the dev server. */
    static MockHttpServletRequestBuilder from(Endpoint e, String host, String origin, String tradeHeader) {
        MockHttpServletRequestBuilder b = request(e.method(), "/api/v1/trading" + e.path())
                .with(r -> {
                    r.setLocalPort(8080);
                    return r;
                });
        if (host != null) {
            b.header("Host", host);
        }
        if (origin != null) {
            b.header("Origin", origin);
        }
        if (tradeHeader != null) {
            b.header("X-Stock-App-Trade", tradeHeader);
        }
        if (e.method() == HttpMethod.POST) {
            b.contentType(MediaType.APPLICATION_JSON)
                    .content("{\"kind\":\"BUY\",\"symbol\":\"F\",\"shares\":1,\"limitPrice\":12.5,\"stopPrice\":11}");
        }
        return b;
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:5173", "http://127.0.0.1:5173"})
    void theAppItselfMayCallEveryEndpoint(String origin) throws Exception {
        for (Endpoint e : ALL) {
            mvc.perform(from(e, "127.0.0.1:8080", origin, "1")).andExpect(status().isOk());
        }
        verify(service).submit(1);
        verify(service).review(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.example", "http://localhost:3000", "http://localhost:5173.evil.example",
            "https://localhost:5173", "null", ""})
    void anotherOriginIsRefusedEverywhere(String origin) throws Exception {
        for (Endpoint e : ALL) {
            mvc.perform(from(e, "127.0.0.1:8080", origin, "1")).andExpect(status().isForbidden());
        }
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"evil.example", "evil.example:8080", "192.168.1.20:8080", "localhost:9999",
            "localhost.evil.example:8080"})
    void anotherHostIsRefusedEverywhere(String host) throws Exception {
        for (Endpoint e : ALL) {
            mvc.perform(from(e, host, "http://localhost:5173", "1")).andExpect(status().isForbidden());
        }
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"192.168.1.20", "::ffff:192.168.1.20", "127.0.0.1, 192.168.1.20", "192.168.1.20,127.0.0.1",
            "evil.example", ""})
    void anotherComputerBehindTheDevServerIsRefusedEverywhere(String callers) throws Exception {
        // "npm run dev -- --host" opens the dev server to the network, and it forwards from this computer
        for (Endpoint e : ALL) {
            mvc.perform(from(e, "127.0.0.1:8080", "http://localhost:5173", "1").header("X-Forwarded-For", callers))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(from(ALL.get(1), "127.0.0.1:8080", "http://localhost:5173", "1")
                .header("X-Forwarded-For", "127.0.0.1", "192.168.1.20")).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "::1", "::ffff:127.0.0.1", "127.0.0.1, ::1"})
    void thisComputerBehindTheDevServerIsAllowed(String callers) throws Exception {
        for (Endpoint e : ALL) {
            mvc.perform(from(e, "127.0.0.1:8080", "http://localhost:5173", "1").header("X-Forwarded-For", callers))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void theCustomHeaderAndTheHostAreRequiredEverywhere() throws Exception {
        for (Endpoint e : ALL) {
            mvc.perform(from(e, "localhost:8080", "http://localhost:5173", null)).andExpect(status().isForbidden());
            mvc.perform(from(e, null, "http://localhost:5173", "1")).andExpect(status().isForbidden());
        }
        verifyNoInteractions(service);
    }

    @Test
    void aMissingOriginIsFineForReadingButNotForAnythingElse() throws Exception {
        // browsers leave Origin out of same-origin GET requests, but always send it with a POST
        for (Endpoint e : ALL) {
            mvc.perform(from(e, "localhost:8080", null, "1"))
                    .andExpect(e.method() == HttpMethod.GET ? status().isOk() : status().isForbidden());
        }
    }

    @Test
    void aRefusedOrderReachesTheUserWithItsReason() throws Exception {
        when(service.review(any())).thenThrow(new TradingService.TradeRefusedException("You have $5.00 of cash"));
        mvc.perform(from(ALL.get(1), "localhost:8080", "http://localhost:5173", "1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("You have $5.00 of cash"));
    }

    @Test
    void refusalsNameTheAddressToUse() throws Exception {
        mvc.perform(from(ALL.get(1), "localhost:8080", "http://localhost:5174", "1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail", containsString("http://localhost:5173")));
    }
}
