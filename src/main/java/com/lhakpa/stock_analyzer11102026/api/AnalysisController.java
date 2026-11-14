package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.application.AnalysisReport;
import com.lhakpa.stock_analyzer11102026.application.AnalysisRunSummary;
import com.lhakpa.stock_analyzer11102026.application.AnalysisService;
import com.lhakpa.stock_analyzer11102026.application.PriceChartResponse;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Research", description = "Read-only stock research analysis")
public class AnalysisController {

    private final AnalysisService service;

    public AnalysisController(AnalysisService service) {
        this.service = service;
    }

    @GetMapping("/stocks/{ticker}/analysis")
    @Operation(summary = "Full explainable CAN SLIM, technical and institutional research report")
    public AnalysisReport analysis(@PathVariable String ticker,
                                   @RequestParam(defaultValue = "DAILY") String timeframe) {
        return service.analyze(ticker, parseTimeframe(timeframe));
    }

    @GetMapping("/stocks/{ticker}/prices")
    @Operation(summary = "OHLCV bars with aligned moving averages for charting")
    public PriceChartResponse prices(@PathVariable String ticker, @RequestParam(defaultValue = "DAILY") String timeframe) {
        return service.prices(ticker, parseTimeframe(timeframe));
    }

    @GetMapping("/stocks/{ticker}/history")
    @Operation(summary = "Previous analysis runs for a ticker (most recent first)")
    public List<AnalysisRunSummary> history(@PathVariable String ticker) {
        return service.history(ticker);
    }

    @GetMapping("/market/regime")
    @Operation(summary = "Current market regime with evidence")
    public MarketRegimeResult regime() {
        return service.marketRegime();
    }

    @GetMapping("/meta")
    @Operation(summary = "Data mode, calculation version and active scoring weights")
    public Meta meta() {
        ScoringProperties p = service.scoringProperties();
        ScoringProperties.Weights w = p.getWeights();
        return new Meta(service.dataMode(), AnalysisService.CALCULATION_VERSION,
                new WeightsView(w.getC(), w.getA(), w.getN(), w.getS(), w.getL(), w.getI(), w.getM()),
                AnalysisService.DISCLAIMER);
    }

    public record Meta(String dataMode, String calculationVersion, WeightsView weights, String disclaimer) {
    }

    public record WeightsView(double c, double a, double n, double s, double l, double i, double m) {
    }

    static Timeframe parseTimeframe(String raw) {
        try {
            return Timeframe.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("timeframe must be DAILY or WEEKLY");
        }
    }

    static class BadRequestException extends RuntimeException {
        BadRequestException(String message) {
            super(message);
        }
    }
}
