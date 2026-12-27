package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.application.CandidateView;
import com.lhakpa.stock_analyzer11102026.application.ScanRunView;
import com.lhakpa.stock_analyzer11102026.application.ScanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Radar", description = "Daily opportunity scan, ranked candidates and run history")
public class ScanController {

    private final ScanService scanService;
    private final ExecutorService scanExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "manual-scan");
        t.setDaemon(true);
        return t;
    });

    public ScanController(ScanService scanService) {
        this.scanService = scanService;
    }

    @PostMapping("/scans")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Trigger a manual scan (runs asynchronously; poll /scans/{id}); 409 if a scan is already running")
    public ScanRunView triggerScan() {
        // Claim the single scan slot now so a second request gets 409; the run row is created inside the scan.
        scanService.claim();
        try {
            scanExecutor.submit(() -> scanService.runClaimed("MANUAL"));
        } catch (RuntimeException e) {
            scanService.release();
            throw e;
        }
        return new ScanRunView(null, "RUNNING", "MANUAL", null, null, 0, 0, 0, 0, null, null, null);
    }

    @GetMapping("/scans")
    @Operation(summary = "Recent scan runs, most recent first")
    public List<ScanRunView> recentScans() {
        return scanService.recentRuns();
    }

    @GetMapping("/scans/{id}")
    @Operation(summary = "One scan run")
    public ScanRunView scan(@PathVariable Long id) {
        return scanService.run(id).orElseThrow(() -> new NotFoundException("Unknown scan id: " + id));
    }

    @GetMapping("/scans/{id}/candidates")
    @Operation(summary = "Ranked candidates of a scan run")
    public List<CandidateView> candidates(@PathVariable Long id) {
        return scanService.candidates(id);
    }

    @GetMapping(value = "/scans/{id}/candidates/{ticker}/report", produces = "application/json")
    @Operation(summary = "Saved Pick Report for one candidate: what the scan saw that day (never re-analyzed)")
    public String pickReport(@PathVariable Long id, @PathVariable String ticker) {
        if (scanService.run(id).isEmpty()) {
            throw new NotFoundException("Unknown scan id: " + id);
        }
        return scanService.pickReport(id, ticker).orElseThrow(() -> new NotFoundException(
                "No saved report for " + ticker.toUpperCase(java.util.Locale.ROOT) + " in scan #" + id
                        + ". Reports are saved only for scans run after the Pick Report was added; run a new scan."));
    }

    @GetMapping("/radar")
    @Operation(summary = "Latest scan: run summary, market regime and ranked candidates")
    public ScanService.RadarResponse radar(@RequestParam(defaultValue = "0") int topN) {
        ScanService.RadarResponse r = scanService.latestRadar()
                .orElseThrow(() -> new NotFoundException("No scan has run yet"));
        if (topN > 0 && r.candidates().size() > topN) {
            return new ScanService.RadarResponse(r.run(), r.regime(), r.candidates().subList(0, topN), r.latest());
        }
        return r;
    }
}
