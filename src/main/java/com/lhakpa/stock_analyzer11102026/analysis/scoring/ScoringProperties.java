package com.lhakpa.stock_analyzer11102026.analysis.scoring;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * All weights and thresholds used by the scoring engine. Defaults form an application-specific proposal,
 * not an official CAN SLIM formula. Override via {@code app.scoring.*}.
 */
@ConfigurationProperties(prefix = "app.scoring")
public class ScoringProperties {

    private Weights weights = new Weights();

    private double quarterlyEpsGrowthPct = 25;
    private double quarterlyRevenueGrowthPct = 20;
    private double annualEpsCagrPct = 25;
    private int minAnnualPeriods = 3;
    private double roePct = 17;
    private double nearHighPct = 5;
    private double withinHighPct = 15;
    private double upDownVolumeRatio = 1.25;
    private double minDollarVolume = 20_000_000;
    private double lowDollarVolume = 5_000_000;
    private double rsExcessStrongPp = 20;
    private double rsExcessModeratePp = 10;
    private int trackedHoldersStrong = 3;
    private int filingStaleDays = 150;
    private double breakoutRvol = 1.4;
    private double maxChasePct = 5;
    private double stopAtrMultiple = 2;
    private double maxLossPct = 8;
    private double profitTargetPct = 20;
    private double strongCanSlim = 75;
    private double strongTechnical = 70;
    private double watchlistCanSlim = 55;
    private double minCompletenessPct = 50;
    private double strongCompletenessPct = 70;
    private int distributionDaysWarning = 5;
    private int distributionDaysUnfavorable = 6;
    private double highVolatilityPct = 30;
    private int staleDataDays = 5;

    public static class Weights {
        private double c = 20;
        private double a = 15;
        private double n = 10;
        private double s = 10;
        private double l = 15;
        private double i = 10;
        private double m = 20;

        public double getC() { return c; }
        public void setC(double c) { this.c = c; }
        public double getA() { return a; }
        public void setA(double a) { this.a = a; }
        public double getN() { return n; }
        public void setN(double n) { this.n = n; }
        public double getS() { return s; }
        public void setS(double s) { this.s = s; }
        public double getL() { return l; }
        public void setL(double l) { this.l = l; }
        public double getI() { return i; }
        public void setI(double i) { this.i = i; }
        public double getM() { return m; }
        public void setM(double m) { this.m = m; }

        public double total() { return c + a + n + s + l + i + m; }
    }

    public Weights getWeights() { return weights; }
    public void setWeights(Weights weights) { this.weights = weights; }
    public double getQuarterlyEpsGrowthPct() { return quarterlyEpsGrowthPct; }
    public void setQuarterlyEpsGrowthPct(double v) { this.quarterlyEpsGrowthPct = v; }
    public double getQuarterlyRevenueGrowthPct() { return quarterlyRevenueGrowthPct; }
    public void setQuarterlyRevenueGrowthPct(double v) { this.quarterlyRevenueGrowthPct = v; }
    public double getAnnualEpsCagrPct() { return annualEpsCagrPct; }
    public void setAnnualEpsCagrPct(double v) { this.annualEpsCagrPct = v; }
    public int getMinAnnualPeriods() { return minAnnualPeriods; }
    public void setMinAnnualPeriods(int v) { this.minAnnualPeriods = v; }
    public double getRoePct() { return roePct; }
    public void setRoePct(double v) { this.roePct = v; }
    public double getNearHighPct() { return nearHighPct; }
    public void setNearHighPct(double v) { this.nearHighPct = v; }
    public double getWithinHighPct() { return withinHighPct; }
    public void setWithinHighPct(double v) { this.withinHighPct = v; }
    public double getUpDownVolumeRatio() { return upDownVolumeRatio; }
    public void setUpDownVolumeRatio(double v) { this.upDownVolumeRatio = v; }
    public double getMinDollarVolume() { return minDollarVolume; }
    public void setMinDollarVolume(double v) { this.minDollarVolume = v; }
    public double getLowDollarVolume() { return lowDollarVolume; }
    public void setLowDollarVolume(double v) { this.lowDollarVolume = v; }
    public double getRsExcessStrongPp() { return rsExcessStrongPp; }
    public void setRsExcessStrongPp(double v) { this.rsExcessStrongPp = v; }
    public double getRsExcessModeratePp() { return rsExcessModeratePp; }
    public void setRsExcessModeratePp(double v) { this.rsExcessModeratePp = v; }
    public int getTrackedHoldersStrong() { return trackedHoldersStrong; }
    public void setTrackedHoldersStrong(int v) { this.trackedHoldersStrong = v; }
    public int getFilingStaleDays() { return filingStaleDays; }
    public void setFilingStaleDays(int v) { this.filingStaleDays = v; }
    public double getBreakoutRvol() { return breakoutRvol; }
    public void setBreakoutRvol(double v) { this.breakoutRvol = v; }
    public double getMaxChasePct() { return maxChasePct; }
    public void setMaxChasePct(double v) { this.maxChasePct = v; }
    public double getStopAtrMultiple() { return stopAtrMultiple; }
    public void setStopAtrMultiple(double v) { this.stopAtrMultiple = v; }
    public double getMaxLossPct() { return maxLossPct; }
    public void setMaxLossPct(double v) { this.maxLossPct = v; }
    public double getProfitTargetPct() { return profitTargetPct; }
    public void setProfitTargetPct(double v) { this.profitTargetPct = v; }
    public double getStrongCanSlim() { return strongCanSlim; }
    public void setStrongCanSlim(double v) { this.strongCanSlim = v; }
    public double getStrongTechnical() { return strongTechnical; }
    public void setStrongTechnical(double v) { this.strongTechnical = v; }
    public double getWatchlistCanSlim() { return watchlistCanSlim; }
    public void setWatchlistCanSlim(double v) { this.watchlistCanSlim = v; }
    public double getMinCompletenessPct() { return minCompletenessPct; }
    public void setMinCompletenessPct(double v) { this.minCompletenessPct = v; }
    public double getStrongCompletenessPct() { return strongCompletenessPct; }
    public void setStrongCompletenessPct(double v) { this.strongCompletenessPct = v; }
    public int getDistributionDaysWarning() { return distributionDaysWarning; }
    public void setDistributionDaysWarning(int v) { this.distributionDaysWarning = v; }
    public int getDistributionDaysUnfavorable() { return distributionDaysUnfavorable; }
    public void setDistributionDaysUnfavorable(int v) { this.distributionDaysUnfavorable = v; }
    public double getHighVolatilityPct() { return highVolatilityPct; }
    public void setHighVolatilityPct(double v) { this.highVolatilityPct = v; }
    public int getStaleDataDays() { return staleDataDays; }
    public void setStaleDataDays(int v) { this.staleDataDays = v; }
}
