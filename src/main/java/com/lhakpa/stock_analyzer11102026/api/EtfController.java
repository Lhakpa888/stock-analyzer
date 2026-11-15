package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.analysis.etf.EtfAnalysisService;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/etfs")
public class EtfController {

    private final EtfAnalysisService etfs;

    public EtfController(EtfAnalysisService etfs) {
        this.etfs = etfs;
    }

    @GetMapping("/{ticker}/analysis")
    @Operation(summary = "Fund-specific research: trend, relative strength, liquidity, 52-week position. "
            + "No CAN SLIM or company financial metrics are computed for ETFs.")
    public ResponseEntity<EtfAnalysisService.EtfReport> analysis(@PathVariable String ticker) {
        return etfs.analyze(ticker).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }
}
