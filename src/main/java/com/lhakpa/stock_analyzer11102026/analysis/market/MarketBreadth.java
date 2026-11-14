package com.lhakpa.stock_analyzer11102026.analysis.market;

import java.time.LocalDate;
import java.util.List;

/**
 * Breadth of a stored universe on one session. Every percentage states its denominator: symbols without enough
 * history for a window are excluded from that window rather than counted as failing it.
 */
public record MarketBreadth(LocalDate asOf, String universeLabel, int universeSize, int measured,
                            List<String> excludedNoBarOnDate,
                            int advancers, int decliners, int unchanged, Double advanceDeclineRatio,
                            int sma50Eligible, Double pctAboveSma50,
                            int sma200Eligible, Double pctAboveSma200,
                            int highLowEligible, int newHighs52w, int newLows52w,
                            List<String> notes) {

    public MarketBreadth {
        excludedNoBarOnDate = List.copyOf(excludedNoBarOnDate);
        notes = List.copyOf(notes);
    }
}
