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
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

    @Test
    void pickReportIsServedVerbatimFromTheSnapshot() throws Exception {
        when(service.run(7L)).thenReturn(java.util.Optional.of(new com.lhakpa.stock_analyzer11102026.application.ScanRunView(
                7L, "COMPLETED", "MANUAL", "DEMO", "X", 6, 6, 1, 5, null, null, null)));
        when(service.pickReport(7L, "amd")).thenReturn(java.util.Optional.of("{\"ticker\":\"AMD\",\"scanRunId\":7}"));
        mvc.perform(get("/api/v1/scans/7/candidates/amd/report")).andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("AMD"))
                .andExpect(jsonPath("$.scanRunId").value(7));
    }

    @Test
    void olderScanWithoutASnapshotIs404WithAClearMessage() throws Exception {
        when(service.run(3L)).thenReturn(java.util.Optional.of(new com.lhakpa.stock_analyzer11102026.application.ScanRunView(
                3L, "COMPLETED", "MANUAL", "DEMO", "X", 6, 6, 1, 5, null, null, null)));
        when(service.pickReport(3L, "AMD")).thenReturn(java.util.Optional.empty());
        mvc.perform(get("/api/v1/scans/3/candidates/AMD/report")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("No saved report for AMD in scan #3")));
    }

    @Test
    void pickReportForAnUnknownScanIs404() throws Exception {
        when(service.run(99L)).thenReturn(java.util.Optional.empty());
        mvc.perform(get("/api/v1/scans/99/candidates/AMD/report")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Unknown scan id: 99"));
    }
}
