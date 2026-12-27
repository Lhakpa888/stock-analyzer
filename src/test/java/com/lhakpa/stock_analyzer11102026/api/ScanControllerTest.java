package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.application.ScanService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ScanControllerTest {

    final ScanService service = mock(ScanService.class);
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ScanController(service))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void triggerClaimsTheSlotBeforeReturningAndRunsTheClaimedScan() throws Exception {
        mvc.perform(post("/api/v1/scans")).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RUNNING"));
        verify(service).claim();
        verify(service, timeout(5_000)).runClaimed("MANUAL");
    }

    @Test
    void secondTriggerWhileAScanRunsIs409WithAClearMessage() throws Exception {
        doThrow(new ScanService.ScanInProgressException()).when(service).claim();
        mvc.perform(post("/api/v1/scans"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Scan already running"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("already running")));
        verify(service, never()).runClaimed("MANUAL");
    }
}
