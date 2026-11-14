package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.paper.PaperPosition;
import com.lhakpa.stock_analyzer11102026.paper.PaperTradingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/paper")
@Tag(name = "Paper trading", description = "Internal ledger over stored bars; no broker routing")
public class PaperController {

    private final PaperTradingService service;

    public PaperController(PaperTradingService service) {
        this.service = service;
    }

    public record OpenRequest(String symbol, double shares) {
    }

    @GetMapping("/positions")
    @Operation(summary = "All paper positions; open ones marked at the latest stored close")
    public List<PaperPosition> positions() {
        return service.list();
    }

    @PostMapping("/positions")
    @Operation(summary = "Open a position at the latest stored close with an ATR-based stop")
    public PaperPosition open(@RequestBody OpenRequest req) {
        return service.open(req.symbol(), req.shares());
    }

    @PostMapping("/positions/{id}/close")
    @Operation(summary = "Close a position manually at the latest stored close")
    public PaperPosition close(@PathVariable long id) {
        return service.close(id);
    }

    @PostMapping("/refresh")
    @Operation(summary = "Apply exit rules to open positions from stored bars; returns positions closed")
    public Map<String, Integer> refresh() {
        return Map.of("closed", service.refresh());
    }
}
