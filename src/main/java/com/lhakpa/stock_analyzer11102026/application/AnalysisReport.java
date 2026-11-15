package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.analysis.canslim.CanSlimResult;
import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBias;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ClassificationResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TradeSetup;
import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Full, traceable research report for one ticker. The scores are intentionally kept separate. */
public record AnalysisReport(
        String ticker,
        String companyName,
        Timeframe timeframe,
        LocalDate asOf,
        Instant generatedAt,
        String calculationVersion,
        String dataMode,
        boolean synthetic,
        ClassificationResult classification,
        CanSlimResult canSlim,
        ComponentScore technicalScore,
        ComponentScore institutionalConviction,
        FinancialHealthResult financialHealth,
        double dataCompletenessPct,
        TechnicalSnapshot technical,
        TradeSetup tradeSetup,
        MarketRegimeResult marketRegime,
        DirectionalBias forecast,
        HoldingsSummary holdings,
        List<String> strengths,
        List<String> weaknesses,
        List<String> unavailableMetrics,
        List<String> dataWarnings,
        List<SourceEntry> dataSources,
        Explanation explanation,
        String disclaimer) {

    public record SourceEntry(String dataset, DataSourceInfo info) {
    }

    /** Templated from computed outputs only; contains no generated statistics or external claims. */
    public record Explanation(String summary, List<String> whyQualified, List<String> whatInvalidates,
                              List<String> missingEvidence) {
    }
}
