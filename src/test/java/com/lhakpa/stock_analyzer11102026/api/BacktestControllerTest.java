package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestEngine;
import com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BacktestControllerTest {

    final BacktestService service = mock(BacktestService.class);
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new BacktestController(service))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    void send(String json, int expected) throws Exception {
        mvc.perform(post("/api/v1/backtests").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().is(expected));
    }

    @Test
    void anOldRequestWithoutTheNewFieldsKeepsTodaysDefaults() throws Exception {
        send("{\"strategy\":\"breakout\",\"symbols\":[\"AMD\"]}", 200);
        verify(service).run(List.of("AMD"), "breakout", null, null, BacktestService.DEFAULT_COST_BPS, 0.0,
                BacktestEngine.Sizing.ALL_IN, 0.0, null);
    }

    @Test
    void passedSettingsReachTheEngine() throws Exception {
        send("{\"strategy\":\"breakout\",\"symbols\":[],\"costBps\":7.5,\"slippageBps\":5,"
                + "\"sizing\":\"risk_based\",\"riskPct\":0.01,\"oosFrom\":\"2025-06-02\"}", 200);
        verify(service).run(List.of(), "breakout", null, null, 7.5, 5.0, BacktestEngine.Sizing.RISK_BASED, 0.01,
                LocalDate.of(2025, 6, 2));
    }

    @Test
    void allInIgnoresAMissingRisk() throws Exception {
        send("{\"strategy\":\"breakout\",\"sizing\":\"ALL_IN\",\"costBps\":0,\"slippageBps\":0}", 200);
        verify(service).run(null, "breakout", null, null, 0.0, 0.0, BacktestEngine.Sizing.ALL_IN, 0.0, null);
    }

    @Test
    void badSettingsAre400WithAReason() throws Exception {
        String[][] bad = {
                {"{\"strategy\":\"breakout\",\"costBps\":-1}", "costBps"},
                {"{\"strategy\":\"breakout\",\"slippageBps\":-0.5}", "slippageBps"},
                {"{\"strategy\":\"breakout\",\"sizing\":\"HALF_IN\"}", "sizing"},
                {"{\"strategy\":\"breakout\",\"sizing\":\"RISK_BASED\"}", "riskPct"},
                {"{\"strategy\":\"breakout\",\"sizing\":\"RISK_BASED\",\"riskPct\":0}", "riskPct"},
                {"{\"strategy\":\"breakout\",\"sizing\":\"RISK_BASED\",\"riskPct\":1.5}", "riskPct"},
                {"{\"strategy\":\"breakout\",\"riskPct\":-0.01}", "riskPct"},
        };
        for (String[] b : bad) {
            mvc.perform(post("/api/v1/backtests").contentType(MediaType.APPLICATION_JSON).content(b[0]))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value(containsString(b[1])));
        }
        verify(service, never()).run(any(), any(), any(), any(), anyDouble(), anyDouble(), any(), anyDouble(), any());
    }

    @Test
    void nonFiniteCostIsRejected() throws Exception {
        // JSON has no NaN/Infinity literal; a huge number that overflows to Infinity is the reachable case
        mvc.perform(post("/api/v1/backtests").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"strategy\":\"breakout\",\"costBps\":1e400}"))
                .andExpect(status().isBadRequest());
        verify(service, never()).run(any(), eq("breakout"), any(), any(), anyDouble(), anyDouble(), any(), anyDouble(),
                any());
    }
}
