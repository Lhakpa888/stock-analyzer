package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore;
import com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog;
import com.lhakpa.stock_analyzer11102026.universe.UniverseRefreshService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/universes")
public class UniverseController {

    private final UniverseCatalog catalog;
    private final SymbolMasterStore store;
    private final UniverseRefreshService refresh;

    public UniverseController(UniverseCatalog catalog, SymbolMasterStore store,
                              UniverseRefreshService refresh) {
        this.catalog = catalog;
        this.store = store;
        this.refresh = refresh;
    }

    public record UniverseInfo(String name, int symbols, Instant lastRefresh) { }

    @GetMapping
    public Map<String, Object> list() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dynamic", List.of(UniverseCatalog.ALPACA_LIQUID));
        out.put("stored", UniverseCatalog.STORED.stream().sorted()
                .map(n -> new UniverseInfo(n, catalog.count(n),
                        store.lastRefresh(n.equals("NASDAQ_ALL") || n.equals("NASDAQ_ETFS")
                                || n.equals("ETFS") || n.equals("ALL")
                                ? com.lhakpa.stock_analyzer11102026.universe.NasdaqTradedParser.SOURCE : n)))
                .toList());
        return out;
    }

    @GetMapping("/{name}/symbols")
    public Map<String, Object> symbols(@PathVariable String name,
                                       @RequestParam(defaultValue = "500") int limit) {
        List<String> all = catalog.symbols(name);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("universe", name.toUpperCase(java.util.Locale.ROOT));
        out.put("total", all.size());
        out.put("symbols", all.stream().limit(Math.max(1, limit)).toList());
        out.put("truncated", all.size() > limit);
        return out;
    }

    @PostMapping("/refresh")
    public Map<String, Object> refresh() {
        return Map.of("refreshed", refresh.refreshAll());
    }
}
