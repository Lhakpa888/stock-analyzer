package com.lhakpa.stock_analyzer11102026.domain;

/**
 * Bar timeframe with the lookback periods used for analysis.
 * Weekly moving averages (4/10/40 weeks) approximate the daily 20/50/200-day averages.
 */
public enum Timeframe {
    DAILY(252, 63, 20, 50, 200),
    WEEKLY(52, 13, 4, 10, 40);

    private final int barsPerYear;
    private final int barsPerQuarter;
    private final int maShort;
    private final int maMid;
    private final int maLong;

    Timeframe(int barsPerYear, int barsPerQuarter, int maShort, int maMid, int maLong) {
        this.barsPerYear = barsPerYear;
        this.barsPerQuarter = barsPerQuarter;
        this.maShort = maShort;
        this.maMid = maMid;
        this.maLong = maLong;
    }

    public int barsPerYear() { return barsPerYear; }
    public int barsPerQuarter() { return barsPerQuarter; }
    public int maShort() { return maShort; }
    public int maMid() { return maMid; }
    public int maLong() { return maLong; }
}
