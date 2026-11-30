package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.watchlist.WatchlistAlert;
import com.lhakpa.stock_analyzer11102026.watchlist.WatchlistItem;
import com.lhakpa.stock_analyzer11102026.watchlist.WatchlistService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/watchlist")
@Tag(name = "Watchlist", description = "Followed symbols with end-of-day breakout, stop and state-change alerts")
public class WatchlistController {

    private final WatchlistService service;

    public WatchlistController(WatchlistService service) {
        this.service = service;
    }

    public record AddRequest(String symbol) {
    }

    @GetMapping
    @Operation(summary = "Watched symbols with the state seen at the last check")
    public List<WatchlistItem> list() {
        return service.list();
    }

    @PostMapping
    @Operation(summary = "Add a symbol; records its starting state and saves its stop level")
    public WatchlistItem add(@RequestBody AddRequest req) {
        return service.add(req.symbol());
    }

    @DeleteMapping("/{symbol}")
    @Operation(summary = "Remove a symbol (its alert history is kept)")
    public ResponseEntity<Void> remove(@PathVariable String symbol) {
        service.remove(symbol);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/check")
    @Operation(summary = "Check every watched symbol now; also runs after each successful price download")
    public WatchlistService.CheckSummary check() {
        return service.check();
    }

    @GetMapping("/alerts")
    @Operation(summary = "Alerts, newest first")
    public List<WatchlistAlert> alerts(@RequestParam(defaultValue = "false") boolean unread) {
        return service.alerts(unread);
    }

    @PostMapping("/alerts/{id}/read")
    @Operation(summary = "Mark one alert read")
    public ResponseEntity<Void> markRead(@PathVariable long id) {
        service.markRead(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/alerts/read-all")
    @Operation(summary = "Mark every unread alert read")
    public Map<String, Integer> markAllRead() {
        return Map.of("updated", service.markAllRead());
    }
}
