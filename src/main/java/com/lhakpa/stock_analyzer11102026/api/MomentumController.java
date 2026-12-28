package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumBacktest;
import com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Momentum", description = "Monthly momentum ranking test; research only, never places or suggests orders")
public class MomentumController {

    private final MomentumService service;

    public MomentumController(MomentumService service) {
        this.service = service;
    }

    @GetMapping("/backtests/momentum")
    @Operation(summary = "Monthly momentum vs SPY and equal weight, with and without the market filter; "
            + "final 30% of months out of sample; after costs")
    public MomentumService.Result backtest() {
        return service.backtest();
    }

    @GetMapping("/backtests/momentum/book")
    @Operation(summary = "The Quantitative Momentum book's version (beta cut, top 10%, smoothest half, quarterly) "
            + "vs the same without the smoothness step, monthly momentum, equal weight and SPY; after costs")
    public MomentumService.BookResult bookBacktest() {
        return service.bookBacktest();
    }

    @GetMapping("/momentum/book/top")
    @Operation(summary = "Today's book ranking: held stocks with beta and smoothness, and every removed stock with "
            + "the step that removed it. A list only")
    public MomentumBacktest.BookRanking bookTop() {
        return service.bookTop();
    }

    @GetMapping("/momentum/top")
    @Operation(summary = "Today's top 20 by 12-1 month momentum, with rank and momentum return. A list only")
    public MomentumBacktest.Ranking top() {
        return service.top();
    }

    @GetMapping("/momentum/history")
    @Operation(summary = "Stored price history and how many months it leaves to test")
    public MomentumService.History history() {
        return service.history();
    }
}
