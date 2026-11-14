package com.lhakpa.stock_analyzer11102026.analysis.market;

public enum MarketRegime {
    FAVORABLE,
    UNCERTAIN,
    UNFAVORABLE,
    /** Benchmark data missing or too short; never treated as favorable. */
    UNKNOWN
}
