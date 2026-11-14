package com.lhakpa.stock_analyzer11102026.analysis.technical;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;

import java.util.ArrayList;
import java.util.List;

import static com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder.round2;

/**
 * Derives a hypothetical entry / invalidation / reward scenario from a technical snapshot.
 * Stop = the tighter of (entry - ATR multiple) and (entry * (1 - max loss %)).
 */
public class TradeSetupEvaluator {

    private final ScoringProperties props;

    public TradeSetupEvaluator(ScoringProperties props) {
        this.props = props;
    }

    public TradeSetup evaluate(TechnicalSnapshot s) {
        SetupPattern p = s.pattern();
        Double price = s.lastClose();
        if (p == SetupPattern.INSUFFICIENT_DATA) {
            return TradeSetup.rejected(p, price, List.of(
                    "Insufficient data: long-term moving average, ATR, pivot or volume history unavailable"));
        }
        if (price < s.smaLong()) {
            return TradeSetup.rejected(p, price, List.of(
                    "Price is below the long-term moving average; no long setup in a downtrend"));
        }
        double entry;
        String rationale;
        TradeSetup.Status status = TradeSetup.Status.VALID;
        List<String> notes = new ArrayList<>();
        switch (p) {
            case BREAKOUT_CONFIRMED -> {
                entry = s.pivot();
                rationale = String.format("Close above pivot %.2f (prior %s-bar high) on %.2fx relative volume",
                        s.pivot(), s.timeframe().maShort(), s.relativeVolume());
            }
            case BREAKOUT_UNCONFIRMED -> {
                return TradeSetup.rejected(p, price, List.of(String.format(
                        "Close above pivot %.2f but relative volume %.2fx is below the %.2fx confirmation threshold",
                        s.pivot(), s.relativeVolume(), props.getBreakoutRvol())));
            }
            case PULLBACK_TO_SUPPORT -> {
                entry = price;
                rationale = "Pullback to a rising moving average within one ATR in an established uptrend";
            }
            case NEAR_PIVOT -> {
                entry = s.pivot();
                status = TradeSetup.Status.PENDING_TRIGGER;
                rationale = String.format("Hypothetical trigger above pivot %.2f; not yet broken out", s.pivot());
                notes.add("Setup requires a close above the pivot on above-average volume to activate");
            }
            default -> {
                return TradeSetup.rejected(p, price, List.of("No identifiable breakout or pullback setup"));
            }
        }

        double atrStop = entry - props.getStopAtrMultiple() * s.atr14();
        double pctStop = entry * (1 - props.getMaxLossPct() / 100.0);
        double stop = Math.max(atrStop, pctStop);
        String stopRationale = atrStop >= pctStop
                ? String.format("%.1f x ATR(14) below entry", props.getStopAtrMultiple())
                : String.format("Capped at %.1f%% maximum loss from entry", props.getMaxLossPct());
        double risk = entry - stop;
        double distance = (price / entry - 1) * 100.0;
        boolean extended = distance > props.getMaxChasePct();
        if (extended) {
            notes.add(String.format("Price is extended %.1f%% above the entry level (limit %.1f%%); risk is elevated",
                    distance, props.getMaxChasePct()));
        }
        if (s.support() != null && s.support() < entry && s.support() > stop) {
            notes.add(String.format("Recent swing low %.2f sits between entry and stop", s.support()));
        }

        List<TradeSetup.RewardScenario> scenarios = new ArrayList<>();
        scenarios.add(scenario("2R", entry, entry + 2 * risk, risk, "Target at twice the risk per share"));
        scenarios.add(scenario("3R", entry, entry + 3 * risk, risk, "Target at three times the risk per share"));
        double pctTarget = entry * (1 + props.getProfitTargetPct() / 100.0);
        scenarios.add(scenario("+" + (int) props.getProfitTargetPct() + "%", entry, pctTarget, risk,
                "Conventional CAN SLIM-style profit-taking zone; not a forecast"));
        if (s.high52w() != null && s.high52w() > entry * 1.01) {
            scenarios.add(scenario("52w high", entry, s.high52w(), risk, "Retest of the 52-week high acts as resistance"));
        }
        List<TradeSetup.HorizonOutlook> horizons = new ArrayList<>();
        for (int[] hz : new int[][]{{5, 1}, {21, 2}, {63, 3}}) {
            int sessions = hz[0];
            double band = s.atr14() * Math.sqrt(sessions);
            String label = switch (hz[1]) { case 1 -> "1 week"; case 2 -> "1 month"; default -> "3 months"; };
            horizons.add(new TradeSetup.HorizonOutlook(label, sessions,
                    round2(entry + band), round2(Math.max(0.01, entry - band)),
                    String.format("ATR(14) %.2f x sqrt(%d sessions) around entry; volatility-scaled band, not a forecast",
                            s.atr14(), sessions)));
        }
        notes.add("Hypothetical scenario only; outcomes are not predicted or guaranteed");

        return new TradeSetup(status, p, round2(price), round2(entry), rationale, round2(stop), stopRationale,
                round2(risk), round2(risk / entry * 100.0), round2(distance), extended, scenarios, horizons, notes);
    }

    private static TradeSetup.RewardScenario scenario(String label, double entry, double target, double risk, String why) {
        double reward = target - entry;
        return new TradeSetup.RewardScenario(label, round2(target), round2(reward), risk == 0 ? 0 : reward / risk, why);
    }
}
