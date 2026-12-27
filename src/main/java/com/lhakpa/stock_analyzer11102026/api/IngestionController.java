package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.application.ProviderGateway;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.IngestionRunner;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;


import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Ingestion", description = "Stored daily price history: idempotent Alpaca ingestion and checkpoints")
public class IngestionController {

    private final IngestionRunner runner;
    private final PriceBarStore store;
    private final ProviderGateway gateway;

    public IngestionController(IngestionRunner runner, PriceBarStore store, ProviderGateway gateway) {
        this.runner = runner;
        this.store = store;
        this.gateway = gateway;
    }

    @PostMapping("/ingestion/runs")
    @Operation(summary = "Start an ingestion run (async). Default symbols: benchmarks + app.ingestion.symbols")
    public ResponseEntity<Map<String, Object>> trigger(@RequestParam(required = false) String symbols) {
        if (!runner.available()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("accepted", false, "reason", "Price ingestion requires LIVE data mode"));
        }
        List<String> requested = symbols == null || symbols.isBlank() ? List.of()
                : Arrays.stream(symbols.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        if (!runner.trigger(requested)) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("accepted", false, "reason", "An ingestion run is already in progress"));
        }
        return ResponseEntity.accepted().body(Map.of("accepted", true,
                "symbols", requested.isEmpty() ? runner.defaultSymbols() : requested));
    }

    @GetMapping("/ingestion/status")
    @Operation(summary = "Current/last run, per-symbol checkpoints, and the SEC data check")
    public Map<String, Object> status() {
        return Map.of("run", runner.status(), "checkpoints", store.checkpoints(), "sec", secCheck());
    }

    /** Whether SEC_USER_AGENT is set ("set"/"not set", never the value) and the last SEC success and error. */
    private Map<String, Object> secCheck() {
        Map<String, Object> out = new LinkedHashMap<>();
        gateway.fundamentalsHealth().ifPresentOrElse(h -> {
            out.put("used", true);
            out.put("userAgent", h.configured() ? "set" : "not set");
            out.put("lastSuccessAt", h.lastSuccessAt());
            out.put("lastError", h.lastError());
            out.put("lastErrorAt", h.lastErrorAt());
        }, () -> out.put("used", false));
        return out;
    }

    @GetMapping("/stocks/{ticker}/stored-bars")
    @Operation(summary = "Stored completed daily bars (adjustment=all), oldest first")
    public List<PriceBar> storedBars(@PathVariable String ticker,
                                     @RequestParam(required = false) LocalDate from,
                                     @RequestParam(required = false) LocalDate to) {
        return store.load(ticker.trim().toUpperCase(Locale.ROOT),
                from == null ? LocalDate.of(1900, 1, 1) : from, to == null ? LocalDate.of(9999, 1, 1) : to);
    }
}
