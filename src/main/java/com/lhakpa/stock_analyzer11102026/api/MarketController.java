package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketBreadth;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketBreadthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/market")
@Tag(name = "Market", description = "Market breadth from stored daily bars")
public class MarketController {

    private final MarketBreadthService breadth;

    public MarketController(MarketBreadthService breadth) {
        this.breadth = breadth;
    }

    @GetMapping("/breadth")
    @Operation(summary = "Point-in-time breadth over stored stocks (benchmarks excluded); defaults to latest stored date")
    public MarketBreadth breadth(@RequestParam(required = false) LocalDate asOf) {
        return breadth.breadth(asOf);
    }
}
