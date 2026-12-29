package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.application.ScanService;
import com.lhakpa.stock_analyzer11102026.persistence.ScanRunEntity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** End-to-end over the real Spring context in demo mode, H2 + Flyway. */
@SpringBootTest(properties = {"app.data.mode=demo", "app.scan.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:api-it;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ApiIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ScanService scanService;

    @Test
    void analysisEndpointReturnsExplainableReportAndRecordsHistory() throws Exception {
        mvc.perform(get("/api/v1/stocks/AAPL/analysis"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("AAPL"))
                .andExpect(jsonPath("$.synthetic").value(true))
                .andExpect(jsonPath("$.canSlim.components", hasSize(7)))
                .andExpect(jsonPath("$.classification.classification", notNullValue()))
                .andExpect(jsonPath("$.explanation.whatInvalidates", notNullValue()))
                .andExpect(jsonPath("$.technical.rsi14", notNullValue()))
                .andExpect(jsonPath("$.financialHealth.methodologyVersion").value("health-2026.11-v1"))
                .andExpect(jsonPath("$.financialHealth.rating", notNullValue()))
                .andExpect(jsonPath("$.financialHealth.components", hasSize(6)))
                .andExpect(jsonPath("$.financialHealth.valuation.unavailable", notNullValue()));

        mvc.perform(get("/api/v1/stocks/AAPL/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()", greaterThanOrEqualTo(1)));
    }

    @Test
    void pricesEndpointReturnsBarsAndAverages() throws Exception {
        mvc.perform(get("/api/v1/stocks/MSFT/prices").param("timeframe", "WEEKLY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timeframe").value("WEEKLY"))
                .andExpect(jsonPath("$.bars.length()", greaterThanOrEqualTo(52)));
    }

    @Test
    void marketRegimeAndMetaEndpoints() throws Exception {
        mvc.perform(get("/api/v1/market/regime")).andExpect(status().isOk())
                .andExpect(jsonPath("$.regime", notNullValue()));
        mvc.perform(get("/api/v1/meta")).andExpect(status().isOk())
                .andExpect(jsonPath("$.dataMode").value("DEMO"))
                .andExpect(jsonPath("$.weights.c").value(20.0));
    }

    @Test
    void unknownTickerIs404() throws Exception {
        mvc.perform(get("/api/v1/stocks/ZZZZ/analysis")).andExpect(status().isNotFound());
    }

    @Test
    void momentumEndpointsAreServedAndSayTooEarlyWithoutHistory() throws Exception {
        mvc.perform(get("/api/v1/backtests/momentum"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.report.verdict").value("TOO_EARLY_TO_TELL"))
                .andExpect(jsonPath("$.history.lookbackYearsSetting").isNumber());
        mvc.perform(get("/api/v1/momentum/top"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.top").isArray());
    }

    @Test
    void bookMomentumEndpointsAreServedAndSayWhyThereIsNoResultWithoutHistory() throws Exception {
        mvc.perform(get("/api/v1/backtests/momentum/book"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.report.versionsTried").value(4))
                .andExpect(jsonPath("$.report.notes[0]").value(org.hamcrest.Matchers.startsWith(
                        "Not enough price history")))
                .andExpect(jsonPath("$.testableRebalances").isNumber())
                .andExpect(jsonPath("$.history.lookbackYearsSetting").isNumber());
        mvc.perform(get("/api/v1/momentum/book/top"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.held").isArray())
                .andExpect(jsonPath("$.removed").isArray());
    }

    @Test
    void completedScanIsServedByRadarAndHistoryEndpoints() throws Exception {
        ScanRunEntity run = scanService.scan("MANUAL");

        mvc.perform(get("/api/v1/radar"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("COMPLETED"))
                .andExpect(jsonPath("$.run.dataMode").value("DEMO"))
                .andExpect(jsonPath("$.regime.regime", notNullValue()))
                .andExpect(jsonPath("$.candidates", notNullValue()));

        mvc.perform(get("/api/v1/scans/{id}", run.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(run.getId()))
                .andExpect(jsonPath("$.universeSize").value(6))
                .andExpect(jsonPath("$.analyzedCount").value(6));

        mvc.perform(get("/api/v1/scans/{id}/candidates", run.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(run.getCandidateCount()));

        mvc.perform(get("/api/v1/scans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()", greaterThanOrEqualTo(1)));
    }

    @Test
    void unknownScanIs404ProblemDetail() throws Exception {
        mvc.perform(get("/api/v1/scans/{id}", 999_999))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void marketBreadthEndpointExplainsEmptyStore() throws Exception {
        mvc.perform(get("/api/v1/market/breadth"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.measured").value(0))
                .andExpect(jsonPath("$.universeLabel", notNullValue()))
                .andExpect(jsonPath("$.notes[0]", notNullValue()));
    }

    @Test
    void backtestEndpointsRespondInDemoMode() throws Exception {
        mvc.perform(get("/api/v1/backtests/strategies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.breakout", notNullValue()))
                .andExpect(jsonPath("$.buyhold", notNullValue()));

        mvc.perform(post("/api/v1/backtests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"strategy\":\"breakout\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategy").value("breakout"))
                .andExpect(jsonPath("$.results").isArray())
                .andExpect(jsonPath("$.notes", notNullValue()));

        mvc.perform(post("/api/v1/backtests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"strategy\":\"buyhold\",\"oosFrom\":\"2020-01-01\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.split.cutoff").value("2020-01-01"))
                .andExpect(jsonPath("$.split.windows").isArray());
    }

    @Test
    void paperOpenWithZeroSharesIs400WithAReason() throws Exception {
        // the paper_position CHECK (shares > 0) used to surface this as a bare 500
        mvc.perform(post("/api/v1/paper/positions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"symbol\":\"AAPL\",\"shares\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("shares")));
    }

    @Test
    void manualScanTriggerIsAccepted() throws Exception {
        int before = scanService.recentRuns().size();
        mvc.perform(post("/api/v1/scans"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.triggerSource").value("MANUAL"));

        long deadline = System.currentTimeMillis() + 60_000;
        while (true) {
            var runs = scanService.recentRuns();
            if (runs.size() > before && runs.stream().noneMatch(r -> "RUNNING".equals(r.status()))) {
                break;
            }
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("manual scan did not finish within 60s");
            }
            Thread.sleep(100);
        }
        org.assertj.core.api.Assertions.assertThat(scanService.recentRuns())
                .anyMatch(r -> "MANUAL".equals(r.triggerSource()) && "COMPLETED".equals(r.status()));
    }

    @Test
    void ingestionIsRejectedInDemoModeSoSyntheticBarsNeverReachTheStore() throws Exception {
        mvc.perform(post("/api/v1/ingestion/runs"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.accepted").value(false));
        mvc.perform(get("/api/v1/ingestion/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.available").value(false))
                .andExpect(jsonPath("$.sec.used").value(false))
                .andExpect(jsonPath("$.checkpoints", hasSize(0)));
        mvc.perform(get("/api/v1/stocks/AAPL/stored-bars"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void scoreboardIsServedAndEmptyWithoutLiveScans() throws Exception {
        mvc.perform(get("/api/v1/scoreboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.benchmark").value("SPY"))
                .andExpect(jsonPath("$.horizons", hasSize(3)))
                .andExpect(jsonPath("$.picks", hasSize(0)))
                .andExpect(jsonPath("$.allPicks[0].verdict").value("TOO_EARLY_TO_TELL"));
    }

    @Test
    void openApiDocsAreServed() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    }

    @Test
    void watchlistAddCheckAlertsAndRemove() throws Exception {
        mvc.perform(post("/api/v1/watchlist").contentType("application/json").content("{\"symbol\":\"nvda\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.symbol").value("NVDA"))
                .andExpect(jsonPath("$.lastState", notNullValue()));
        mvc.perform(post("/api/v1/watchlist").contentType("application/json").content("{\"symbol\":\"NVDA\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/watchlist"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.symbol == 'NVDA')]", hasSize(1)));
        mvc.perform(post("/api/v1/watchlist/check"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checked", greaterThanOrEqualTo(1)));
        mvc.perform(get("/api/v1/watchlist/alerts").param("unread", "true")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/watchlist/alerts/read-all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated", notNullValue()));
        mvc.perform(delete("/api/v1/watchlist/NVDA")).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/watchlist/NVDA")).andExpect(status().isBadRequest());
    }

    @Test
    void managersListSeedsAndRefuseLoadingInDemoMode() throws Exception {
        mvc.perform(get("/api/v1/managers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.cik == '0001067983')].name").value("Berkshire Hathaway Inc"));
        mvc.perform(get("/api/v1/managers/load-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false));
        mvc.perform(post("/api/v1/managers/load"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(false))
                .andExpect(jsonPath("$.reason", notNullValue()));
        mvc.perform(post("/api/v1/managers").contentType("application/json").content("{\"cik\":\"1336528\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/managers/0001067983/holdings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(delete("/api/v1/managers/0001167483")).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/managers/0001167483")).andExpect(status().isBadRequest());
    }

    @Test
    void demoModeKeepsTradingOffAndExplainsWhy() throws Exception {
        mvc.perform(get("/api/v1/trading/overview").header("Host", "localhost:80").header("X-Stock-App-Trade", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offReason", org.hamcrest.Matchers.containsString("DATA_MODE=DEMO")))
                .andExpect(jsonPath("$.positions", hasSize(0)));
        mvc.perform(post("/api/v1/trading/reviews").header("Host", "localhost:80").header("X-Stock-App-Trade", "1")
                        .header("Origin", "http://localhost:5173").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"BUY\",\"symbol\":\"AAPL\",\"shares\":1,\"limitPrice\":10,\"stopPrice\":9}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", org.hamcrest.Matchers.containsString("DATA_MODE=DEMO")));
    }

    @Test
    void anotherWebsiteCannotReachTrading() throws Exception {
        mvc.perform(post("/api/v1/trading/cancel-buys").header("Host", "localhost:80").header("X-Stock-App-Trade", "1")
                .header("Origin", "https://evil.example")).andExpect(status().isForbidden());
        // the browser asks first before sending a custom header from another site, and gets no permission
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .options("/api/v1/trading/cancel-buys").header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "X-Stock-App-Trade"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .doesNotExist("Access-Control-Allow-Origin"));
    }
}
