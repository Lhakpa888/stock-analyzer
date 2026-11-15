package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.analysis.etf.EtfAnalysisService;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketBreadth;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketBreadthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/market")
@Tag(name = "Market", description = "Market breadth from stored daily bars")
public class MarketController {

    private final MarketBreadthService breadth;
    private final EtfAnalysisService etfs;

    /** Select SPDR sector ETFs — configurable via query param; only stored-bar funds report. */
    private static final List<String> DEFAULT_SECTORS =
            List.of("XLK", "XLF", "XLE", "XLV", "XLI", "XLC", "XLY", "XLP", "XLU", "XLB", "XLRE");

    public MarketController(MarketBreadthService breadth, EtfAnalysisService etfs) {
        this.breadth = breadth;
        this.etfs = etfs;
    }

    @GetMapping("/breadth")
    @Operation(summary = "Point-in-time breadth over stored stocks (benchmarks excluded); defaults to latest stored date")
    public MarketBreadth breadth(@RequestParam(required = false) LocalDate asOf) {
        return breadth.breadth(asOf);
    }

    @GetMapping("/sectors")
    @Operation(summary = "Sector relative strength via SPDR sector ETFs; unavailable funds are listed, not skipped silently")
    public Map<String, Object> sectors(@RequestParam(required = false) String symbols) {
        List<String> syms = symbols == null || symbols.isBlank() ? DEFAULT_SECTORS
                : java.util.Arrays.stream(symbols.split(",")).map(String::trim)
                      .map(String::toUpperCase).toList();
        java.util.Map<String, Object> funds = new java.util.LinkedHashMap<>();
        List<String> missing = new java.util.ArrayList<>();
        for (String s : syms) {
            etfs.analyze(s).ifPresentOrElse(r -> funds.put(s, r), () -> missing.add(s));
        }
        return Map.of("funds", funds, "unavailable", missing,
                "note", "sector rotation signal; run ingestion for missing funds");
    }
}
