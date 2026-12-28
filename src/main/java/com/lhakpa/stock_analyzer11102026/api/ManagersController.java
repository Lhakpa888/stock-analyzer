package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.thirteenf.SecThirteenFProvider;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFLoader;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFRunner;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/managers")
@Tag(name = "13F managers", description = "Tracked investment managers and their SEC Form 13F holdings")
public class ManagersController {

    private final ThirteenFStore store;
    private final SecThirteenFProvider provider;
    private final ThirteenFRunner runner;
    private final ThirteenFLoader loader; // null in DEMO mode

    public ManagersController(ThirteenFStore store, SecThirteenFProvider provider, ThirteenFRunner runner,
                              java.util.Optional<ThirteenFLoader> loader) {
        this.store = store;
        this.provider = provider;
        this.runner = runner;
        this.loader = loader.orElse(null);
    }

    public record AddRequest(String cik) {
    }

    @GetMapping
    @Operation(summary = "Tracked managers with their latest loaded quarter")
    public List<SecThirteenFProvider.ManagerSnapshot> managers() {
        return provider.managers();
    }

    @PostMapping
    @Operation(summary = "Track a manager by SEC CIK (name taken from SEC), then load its filings in the background")
    public ThirteenFStore.Manager add(@RequestBody AddRequest req) {
        if (loader == null || !runner.available()) {
            throw new IllegalArgumentException(runner.unavailableReason() != null ? runner.unavailableReason()
                    : "Adding managers requires LIVE data mode and SEC_USER_AGENT");
        }
        ThirteenFStore.Manager m = loader.addManager(req.cik());
        runner.trigger(m.cik()); // false if a load is running; the weekly/next full load picks it up
        return m;
    }

    @DeleteMapping("/{cik}")
    @Operation(summary = "Stop tracking a manager")
    public ResponseEntity<Void> remove(@PathVariable String cik) {
        if (!store.removeManager(cik)) {
            throw new IllegalArgumentException("CIK " + cik + " is not tracked");
        }
        provider.invalidate();
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/load")
    @Operation(summary = "Load new 13F filings for all tracked managers in the background")
    public Map<String, Object> load() {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!runner.available()) {
            out.put("accepted", false);
            out.put("reason", runner.unavailableReason());
            return out;
        }
        boolean accepted = runner.trigger(null);
        out.put("accepted", accepted);
        if (!accepted) {
            out.put("reason", "A load is already running");
        }
        return out;
    }

    @GetMapping("/load-status")
    @Operation(summary = "Status of the current or last 13F load")
    public ThirteenFRunner.Status loadStatus() {
        return runner.status();
    }

    @GetMapping("/{cik}/holdings")
    @Operation(summary = "A manager's latest-quarter holdings with quarter-over-quarter changes")
    public List<SecThirteenFProvider.HoldingRow> holdings(@PathVariable String cik) {
        return provider.managerHoldings(cik);
    }
}
