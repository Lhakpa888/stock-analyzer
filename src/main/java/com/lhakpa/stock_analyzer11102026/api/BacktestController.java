package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestEngine;
import com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/backtests")
@Tag(name = "Backtests", description = "Deterministic strategy backtests over stored daily bars")
public class BacktestController {

    private final BacktestService service;

    public BacktestController(BacktestService service) {
        this.service = service;
    }

    /** {@code oosFrom}: optional held-out boundary — trades entered on/after it are out-of-sample. */
    public record Request(List<String> symbols, String strategy, LocalDate from, LocalDate to, LocalDate oosFrom) {
    }

    @GetMapping("/strategies")
    @Operation(summary = "Available strategy names")
    public Map<String, String> strategies() {
        return service.strategies();
    }

    @PostMapping
    @Operation(summary = "Run a backtest; empty symbols = all stored stocks except benchmarks")
    public BacktestService.Report run(@RequestBody Request req) {
        return service.run(req.symbols(), req.strategy(), req.from(), req.to(), BacktestService.DEFAULT_COST_BPS, 0,
                BacktestEngine.Sizing.ALL_IN, 0, req.oosFrom());
    }
}
