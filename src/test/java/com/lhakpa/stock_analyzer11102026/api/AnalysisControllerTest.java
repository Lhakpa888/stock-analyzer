package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.application.AnalysisService;
import com.lhakpa.stock_analyzer11102026.application.InvalidTickerException;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AnalysisController.class)
class AnalysisControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    AnalysisService service;

    @Test
    void invalidTickerReturns400ProblemDetail() throws Exception {
        when(service.analyze(eq("BAD!"), any())).thenThrow(new InvalidTickerException("Invalid ticker symbol"));
        mvc.perform(get("/api/v1/stocks/BAD!/analysis"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid ticker"));
    }

    @Test
    void unknownTickerReturns404() throws Exception {
        when(service.analyze(eq("ZZZZ"), any())).thenThrow(new TickerNotFoundException("ZZZZ", "Demo"));
        mvc.perform(get("/api/v1/stocks/ZZZZ/analysis"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Ticker 'ZZZZ' not found by Demo"));
    }

    @Test
    void providerOutageReturns503() throws Exception {
        when(service.analyze(eq("AAPL"), any())).thenThrow(new ProviderUnavailableException("Alpaca down"));
        mvc.perform(get("/api/v1/stocks/AAPL/analysis"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Data provider unavailable"));
    }

    @Test
    void invalidTimeframeReturns400() throws Exception {
        mvc.perform(get("/api/v1/stocks/AAPL/analysis").param("timeframe", "HOURLY"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void weeklyTimeframeIsPassedThrough() throws Exception {
        when(service.analyze("AAPL", Timeframe.WEEKLY)).thenThrow(new TickerNotFoundException("AAPL", "weekly-called"));
        mvc.perform(get("/api/v1/stocks/AAPL/analysis").param("timeframe", "weekly"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Ticker 'AAPL' not found by weekly-called"));
    }
}
