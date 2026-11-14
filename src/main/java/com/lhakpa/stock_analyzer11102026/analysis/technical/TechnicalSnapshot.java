package com.lhakpa.stock_analyzer11102026.analysis.technical;

import com.lhakpa.stock_analyzer11102026.domain.Timeframe;

import java.time.LocalDate;
import java.util.List;

/**
 * Indicator values at the last bar. Null means "not computable from the available data".
 * Moving-average periods depend on the timeframe (daily 20/50/200, weekly 4/10/40).
 */
public record TechnicalSnapshot(
        String symbol,
        Timeframe timeframe,
        int barCount,
        LocalDate lastDate,
        Double lastClose,
        Double smaShort,
        Double smaMid,
        Double smaLong,
        Boolean smaLongRising,
        Double ema21,
        Double rsi14,
        Double macd,
        Double macdSignal,
        Double macdHistogram,
        Double atr14,
        Double atrPct,
        Double relativeVolume,
        Double avgVolume50,
        Double avgDollarVolume50,
        Double rollingVwap20,
        Double high52w,
        Double low52w,
        Double pctBelowHigh52w,
        Double pctAboveLow52w,
        Boolean newHigh52w,
        Double pivot,
        Double support,
        SetupPattern pattern,
        Double upDownVolumeRatio50,
        Integer accumulationDays25,
        Integer distributionDays25,
        Double perf3mPct,
        Double perf6mPct,
        Double perf12mPct,
        Double weightedPerformancePct,
        List<String> warnings) {

    public TechnicalSnapshot {
        warnings = List.copyOf(warnings);
    }

    public boolean hasLongTermData() {
        return smaLong != null && smaLongRising != null;
    }
}
