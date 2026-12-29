package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.trading.TradeOrder;
import com.lhakpa.stock_analyzer11102026.trading.TradingAccessGuard;
import com.lhakpa.stock_analyzer11102026.trading.TradingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/trading")
@Tag(name = "Trading", description = "Orders at Alpaca, each one reviewed and placed by the user")
public class TradingController {

    private final TradingService service;
    private final TradingAccessGuard guard;

    public TradingController(TradingService service, TradingAccessGuard guard) {
        this.service = service;
        this.guard = guard;
    }

    /** Runs before every endpoint in this class. */
    @ModelAttribute
    void onlyFromThisApp(HttpServletRequest request) {
        guard.check(request);
    }

    @GetMapping("/overview")
    @Operation(summary = "Cash, positions, open orders and history at Alpaca, or why trading is off")
    public TradingService.Overview overview() {
        return service.overview();
    }

    @PostMapping("/reviews")
    @Operation(summary = "Check and save an order for the user to confirm; sends nothing to Alpaca")
    public TradingService.Review review(@RequestBody TradingService.ReviewRequest req) {
        return service.review(req);
    }

    @PostMapping("/orders/{id}/submit")
    @Operation(summary = "Place a reviewed order; each review can be placed once")
    public TradeOrder submit(@PathVariable long id) {
        return service.submit(id);
    }

    @PostMapping("/orders/{id}/check")
    @Operation(summary = "Ask Alpaca again about an order whose outcome is unknown; never sends it again")
    public TradeOrder check(@PathVariable long id) {
        return service.check(id);
    }

    @PostMapping("/cancel-buys")
    @Operation(summary = "Cancel every unfilled buy; protective stops stay")
    public TradingService.CancelResult cancelBuys() {
        return service.cancelUnfilledBuys();
    }
}
