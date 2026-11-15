package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.analysis.candle.CandleAnalysisService;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/stocks")
public class CandleController {

    public record Candle(String date, double open, double high, double low, double close, long volume) { }

    private final PriceBarStore bars;
    private final CandleAnalysisService candles;

    public CandleController(PriceBarStore bars, CandleAnalysisService candles) {
        this.bars = bars;
        this.candles = candles;
    }

    /** OHLCV series + candle interpretation — the chart data source. */
    @GetMapping("/{ticker}/candles")
    @Operation(summary = "Stored daily bars plus candlestick patterns, structure, S/R, breakout/pullback")
    public ResponseEntity<Map<String, Object>> candles(
            @PathVariable String ticker, @RequestParam(defaultValue = "300") int limit) {
        String sym = ticker.toUpperCase(Locale.ROOT);
        List<PriceBar> all = bars.load(sym, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        if (all.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        List<PriceBar> slice = all.size() > limit ? all.subList(all.size() - limit, all.size()) : all;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticker", sym);
        out.put("candles", slice.stream()
                .map(b -> new Candle(b.date().toString(), b.open(), b.high(), b.low(), b.close(), b.volume()))
                .toList());
        out.put("analysis", candles.analyze(sym).orElse(null));
        return ResponseEntity.ok(out);
    }
}
