package com.lhakpa.stock_analyzer11102026.analysis.market;

import java.time.LocalDate;
import java.util.List;

public record MarketRegimeResult(MarketRegime regime, LocalDate asOf, List<IndexHealth> indexes, List<String> evidence,
                                 List<String> missing) {

    public record IndexHealth(String symbol, Double close, Double sma50, Double sma200, Integer distributionDays25,
                              Double realizedVol20Pct, int healthPoints, boolean sufficientData) {
    }

    public MarketRegimeResult {
        indexes = List.copyOf(indexes);
        evidence = List.copyOf(evidence);
        missing = List.copyOf(missing);
    }
}
