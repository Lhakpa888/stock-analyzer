package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeResult;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;

import java.time.LocalDate;

/**
 * Inputs for CAN SLIM scoring. {@code benchmark} and {@code holdings} may be null when unavailable.
 * {@code asOf} is the decision date; scorers ignore any data published after it.
 */
public record CanSlimInput(FundamentalsSnapshot fundamentals, TechnicalSnapshot stock, TechnicalSnapshot benchmark,
                           HoldingsSummary holdings, MarketRegimeResult market, LocalDate asOf) {
}
