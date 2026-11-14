package com.lhakpa.stock_analyzer11102026.analysis.scoring;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TradeSetup;

import java.util.List;

public record ClassificationInput(double canSlimScore, double technicalScore, MarketRegime regime,
                                  List<ComponentScore> components, TradeSetup setup, double completenessPct) {
}
