package com.lhakpa.stock_analyzer11102026.analysis.market;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.Indicators;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static java.lang.String.format;

/**
 * Classifies the market regime from daily index-proxy series (e.g. SPY, QQQ).
 * <ul>
 *   <li>Health (0–4 per index): close &gt; SMA200, close &gt; SMA50, SMA50 &gt; SMA200, distribution days &lt; warning level.</li>
 *   <li>UNFAVORABLE: any index below SMA200 with SMA50 &lt; SMA200, or distribution days ≥ unfavorable level.</li>
 *   <li>FAVORABLE: every index at 4/4 and 20-day realized volatility below the high-volatility level.</li>
 *   <li>UNCERTAIN otherwise; UNKNOWN when any index lacks 200 bars.</li>
 * </ul>
 */
public class MarketRegimeAnalyzer {

    private static final int REQUIRED = 200;
    private final ScoringProperties props;

    public MarketRegimeAnalyzer(ScoringProperties props) {
        this.props = props;
    }

    public MarketRegimeResult analyze(List<PriceSeries> indexes) {
        List<MarketRegimeResult.IndexHealth> health = new ArrayList<>();
        List<String> evidence = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        LocalDate asOf = null;
        boolean unknown = indexes.isEmpty();
        boolean unfavorable = false;
        boolean allHealthy = true;

        for (PriceSeries s : indexes) {
            if (s.size() < REQUIRED + 1) {
                missing.add(format("%s: only %d bars, %d required for regime analysis", s.symbol(), s.size(), REQUIRED + 1));
                health.add(new MarketRegimeResult.IndexHealth(s.symbol(), s.isEmpty() ? null : s.last().close(), null, null,
                        null, null, 0, false));
                unknown = true;
                continue;
            }
            asOf = asOf == null || s.last().date().isBefore(asOf) ? s.last().date() : asOf;
            double[] c = s.closes();
            double[] v = s.volumes();
            double close = c[c.length - 1];
            double sma50 = Indicators.lastOf(Indicators.sma(c, 50));
            double sma200 = Indicators.lastOf(Indicators.sma(c, 200));
            int dist = distributionDays(c, v, 25);
            double vol = Indicators.realizedVolatilityPct(c, 20, 252);

            int points = 0;
            points += close > sma200 ? 1 : 0;
            points += close > sma50 ? 1 : 0;
            points += sma50 > sma200 ? 1 : 0;
            points += dist < props.getDistributionDaysWarning() ? 1 : 0;
            health.add(new MarketRegimeResult.IndexHealth(s.symbol(), close, sma50, sma200, dist, vol, points, true));
            evidence.add(format("%s close %.2f vs SMA50 %.2f / SMA200 %.2f, %d distribution days (25 sessions), "
                    + "20d realized vol %.1f%%, health %d/4", s.symbol(), close, sma50, sma200, dist, vol, points));

            if ((close < sma200 && sma50 < sma200) || dist >= props.getDistributionDaysUnfavorable()) {
                unfavorable = true;
                evidence.add(s.symbol() + " meets an unfavorable condition (downtrend or distribution cluster)");
            }
            if (points < 4 || vol >= props.getHighVolatilityPct()) {
                allHealthy = false;
            }
        }
        missing.add("Market breadth (advance/decline data not available from configured providers)");

        MarketRegime regime;
        if (unknown) {
            regime = MarketRegime.UNKNOWN;
        } else if (unfavorable) {
            regime = MarketRegime.UNFAVORABLE;
        } else if (allHealthy) {
            regime = MarketRegime.FAVORABLE;
        } else {
            regime = MarketRegime.UNCERTAIN;
        }
        return new MarketRegimeResult(regime, asOf, health, evidence, missing);
    }

    /** Index decline of at least 0.2% on volume higher than the prior session. */
    static int distributionDays(double[] c, double[] v, int window) {
        int count = 0;
        for (int i = Math.max(1, c.length - window); i < c.length; i++) {
            if ((c[i] / c[i - 1] - 1) * 100.0 <= -0.2 && v[i] > v[i - 1]) {
                count++;
            }
        }
        return count;
    }
}
