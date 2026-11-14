package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;

import java.util.List;

/** Bars plus moving averages aligned index-by-index with {@code bars} (null where undefined). */
public record PriceChartResponse(String symbol, Timeframe timeframe, List<PriceBar> bars, int maShortPeriod,
                                 int maMidPeriod, int maLongPeriod, List<Double> smaShort, List<Double> smaMid,
                                 List<Double> smaLong, DataSourceInfo source) {
}
