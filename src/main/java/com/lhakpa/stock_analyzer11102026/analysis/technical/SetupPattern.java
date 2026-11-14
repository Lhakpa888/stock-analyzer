package com.lhakpa.stock_analyzer11102026.analysis.technical;

public enum SetupPattern {
    /** Close above the prior pivot (highest high of the preceding window) on above-threshold relative volume. */
    BREAKOUT_CONFIRMED,
    /** Close above the pivot without volume confirmation; treated as an invalid breakout signal. */
    BREAKOUT_UNCONFIRMED,
    /** Uptrend with price within one ATR of the short or mid moving average, below the recent high. */
    PULLBACK_TO_SUPPORT,
    /** Uptrend with price within 5% below the pivot; awaiting a breakout trigger. */
    NEAR_PIVOT,
    NONE,
    INSUFFICIENT_DATA
}
