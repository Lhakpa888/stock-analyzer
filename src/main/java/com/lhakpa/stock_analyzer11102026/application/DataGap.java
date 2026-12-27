package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.analysis.canslim.CanSlimResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;

import static java.lang.String.format;

/**
 * Why a stock is "Insufficient data", in plain words.
 * @param cause   short and the same for every stock with this cause, so a scan can count them
 * @param message the full sentence shown on Analyze and Radar, with this stock's numbers
 */
public record DataGap(String cause, String message) {

    static final String PREFIX = "Insufficient data: ";

    /**
     * Null when the data is enough to classify: completeness at or above the minimum and a technical score.
     * @param fundamentalsCause why earnings data is missing today, or null when it loaded
     */
    static DataGap of(CanSlimResult canSlim, ComponentScore technical, TechnicalSnapshot snapshot, Timeframe tf,
                      String fundamentalsCause, ScoringProperties props) {
        boolean lowCompleteness = canSlim.completenessPct() < props.getMinCompletenessPct();
        boolean shortHistory = technical.status() == ComponentScore.Status.INSUFFICIENT_DATA;
        if (!lowCompleteness && !shortHistory) {
            return null;
        }
        String completeness = format("%.0f%% of CAN SLIM inputs were available; %.0f%% is needed.",
                canSlim.completenessPct(), props.getMinCompletenessPct());
        if (lowCompleteness && fundamentalsCause != null) {
            return gap(fundamentalsCause, completeness);
        }
        if (shortHistory) {
            boolean daily = tf == Timeframe.DAILY;
            return gap(format("price history is too short for the %d-%s average", tf.maLong(), daily ? "day" : "week"),
                    format("%d %s bars are available; %d are needed.", snapshot.barCount(),
                            daily ? "daily" : "weekly", TechnicalAnalyzer.requiredBars(tf)));
        }
        return gap("too few CAN SLIM inputs were available", completeness);
    }

    private static DataGap gap(String cause, String detail) {
        return new DataGap(cause, PREFIX + cause + ". " + detail);
    }
}
