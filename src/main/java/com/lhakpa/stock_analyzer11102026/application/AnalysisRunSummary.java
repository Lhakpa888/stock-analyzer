package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunEntity;

import java.time.Instant;
import java.time.LocalDate;

public record AnalysisRunSummary(Long id, String ticker, String timeframe, String classification, double canSlimScore,
                                 double technicalScore, double institutionalScore, double completenessPct,
                                 String marketRegime, String dataMode, String calculationVersion, LocalDate asOf,
                                 Instant createdAt) {

    public static AnalysisRunSummary from(AnalysisRunEntity e) {
        return new AnalysisRunSummary(e.getId(), e.getTicker(), e.getTimeframe(), e.getClassification(),
                e.getCanSlimScore(), e.getTechnicalScore(), e.getInstitutionalScore(), e.getCompletenessPct(),
                e.getMarketRegime(), e.getDataMode(), e.getCalculationVersion(), e.getAsOfDate(), e.getCreatedAt());
    }
}
