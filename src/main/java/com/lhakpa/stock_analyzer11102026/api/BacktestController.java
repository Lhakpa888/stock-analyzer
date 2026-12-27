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

    /**
     * {@code oosFrom}: optional held-out boundary — trades entered on/after it are out-of-sample.
     * Optional trading settings, defaulting to today's behavior when missing: {@code costBps} 5, {@code slippageBps}
     * 0, {@code sizing} ALL_IN, {@code riskPct} 0. {@code riskPct} is a fraction (0.01 = 1% of equity per trade) and
     * is required, above 0 and at most 1, for RISK_BASED sizing.
     */
    public record Request(List<String> symbols, String strategy, LocalDate from, LocalDate to, LocalDate oosFrom,
                          Double costBps, Double slippageBps, String sizing, Double riskPct) {
    }

    @GetMapping("/strategies")
    @Operation(summary = "Available strategy names")
    public Map<String, String> strategies() {
        return service.strategies();
    }

    @PostMapping
    @Operation(summary = "Run a backtest; empty symbols = all stored stocks except benchmarks")
    public BacktestService.Report run(@RequestBody Request req) {
        double cost = nonNegative("costBps", req.costBps(), BacktestService.DEFAULT_COST_BPS);
        double slippage = nonNegative("slippageBps", req.slippageBps(), 0);
        BacktestEngine.Sizing sizing = sizing(req.sizing());
        double risk = nonNegative("riskPct", req.riskPct(), 0);
        if (risk > 1) {
            throw new IllegalArgumentException("riskPct is a fraction of equity and must be at most 1 (0.01 = 1%)");
        }
        if (sizing == BacktestEngine.Sizing.RISK_BASED && !(risk > 0)) {
            throw new IllegalArgumentException("RISK_BASED sizing needs riskPct above 0 and at most 1 (0.01 = 1%)");
        }
        return service.run(req.symbols(), req.strategy(), req.from(), req.to(), cost, slippage, sizing, risk,
                req.oosFrom());
    }

    private static double nonNegative(String name, Double value, double fallback) {
        if (value == null) {
            return fallback;
        }
        if (!Double.isFinite(value) || value < 0) {
            throw new IllegalArgumentException(name + " must be a finite number of at least 0, got " + value);
        }
        return value;
    }

    private static BacktestEngine.Sizing sizing(String raw) {
        if (raw == null || raw.isBlank()) {
            return BacktestEngine.Sizing.ALL_IN;
        }
        try {
            return BacktestEngine.Sizing.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("sizing must be ALL_IN or RISK_BASED, got " + raw);
        }
    }
}
