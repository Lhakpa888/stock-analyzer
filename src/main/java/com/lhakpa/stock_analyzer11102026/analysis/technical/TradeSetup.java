package com.lhakpa.stock_analyzer11102026.analysis.technical;

import java.util.List;

/**
 * Hypothetical research scenario for a potential position. Not a price prediction or order instruction.
 */
public record TradeSetup(
        Status status,
        SetupPattern pattern,
        Double currentPrice,
        Double entry,
        String entryRationale,
        Double stop,
        String stopRationale,
        Double riskPerShare,
        Double riskPct,
        Double distanceFromEntryPct,
        boolean extended,
        List<RewardScenario> scenarios,
        List<HorizonOutlook> horizons,
        List<String> notes) {

    public enum Status { VALID, PENDING_TRIGGER, REJECTED }

    public record RewardScenario(String label, double target, double rewardPerShare, double riskReward, String assumption) {
    }

    /**
     * Volatility-scaled expected-move band for a research horizon. Deterministic: band = ATR(14) x sqrt(sessions)
     * centered on the entry level. It is a range, not a forecast and carries no probability claim.
     */
    public record HorizonOutlook(String label, int sessions, double upperBand, double lowerBand, String basis) {
    }

    public TradeSetup {
        scenarios = List.copyOf(scenarios);
        horizons = List.copyOf(horizons);
        notes = List.copyOf(notes);
    }

    public static TradeSetup rejected(SetupPattern pattern, Double price, List<String> reasons) {
        return new TradeSetup(Status.REJECTED, pattern, price, null, null, null, null, null, null, null, false,
                List.of(), List.of(), reasons);
    }
}
