package com.lhakpa.stock_analyzer11102026.analysis.forecast;

import com.lhakpa.stock_analyzer11102026.analysis.candle.CandleAnalysisService;
import com.lhakpa.stock_analyzer11102026.analysis.candle.CandleAnalysisService.CandleReport;
import com.lhakpa.stock_analyzer11102026.analysis.candle.CandleAnalysisService.InterpretedPattern;
import com.lhakpa.stock_analyzer11102026.analysis.candle.MarketStructure;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegime;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static java.lang.String.format;

/**
 * Deterministic directional-bias score (0-100) for the next ~20 sessions, built from the same
 * evidence the rest of the report uses: trend, momentum, market structure, candlestick patterns,
 * volume, and market regime. Weighted multi-factor model (method tag {@code directional-bias-v1})
 * - every factor reports points and a plain-language detail so the score is fully traceable.
 * <p>This is a rules-based bias, not a price prediction: no future data is used and the expected
 * range is an ATR-derived volatility band, not a price target.</p>
 */
public class DirectionalBiasService {

    private static final String METHOD = "directional-bias-v1";
    private static final int HORIZON_DAYS = 20;
    private static final int MIN_BARS = 60;

    public DirectionalBias score(List<PriceBar> bars, TechnicalSnapshot tech, MarketRegime regime, Clock clock) {
        List<DirectionalBias.Factor> factors = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        List<String> risks = new ArrayList<>();

        if (bars == null || bars.size() < MIN_BARS) {
            reasons.add(format("Only %d bars of history - %d required for a bias score",
                    bars == null ? 0 : bars.size(), MIN_BARS));
            return new DirectionalBias(50, DirectionalBias.Bias.NEUTRAL, List.of(), reasons, risks,
                    null, METHOD);
        }

        CandleReport candle = CandleAnalysisService.analyzeBars("?", bars, clock);
        double close = tech != null && tech.lastClose() != null ? tech.lastClose() : bars.get(bars.size() - 1).close();
        double[] closes = bars.stream().mapToDouble(PriceBar::close).toArray();

        // -- Trend (25): where price sits vs the long/medium averages + swing structure --
        int trend = 0;
        StringBuilder td = new StringBuilder();
        if (above(tech, "smaLong")) { trend += 8; td.append("close>SMA200 "); } else { td.append("close<SMA200 "); }
        if (above(tech, "smaMid")) { trend += 6; td.append("close>SMA50 "); } else { td.append("close<SMA50 "); }
        if (maCross(tech)) { trend += 5; td.append("SMA50>SMA200 "); } else { td.append("SMA50<SMA200 "); }
        switch (trend(candle)) {
            case "UPTREND" -> { trend += 6; td.append("uptrend structure"); }
            case "SIDEWAYS" -> { trend += 3; td.append("sideways structure"); }
            default -> td.append(trend(candle).toLowerCase(Locale.ROOT)).append(" structure");
        }
        factors.add(new DirectionalBias.Factor("Trend", trend, 25, td.toString().trim()));

        // -- Momentum (25): RSI, MACD histogram, 3m/6m trailing returns --
        int mom = 0;
        StringBuilder md = new StringBuilder();
        Double rsi = tech != null ? tech.rsi14() : null;
        if (rsi != null) {
            int pts = rsi >= 50 && rsi <= 70 ? 8 : rsi >= 40 && rsi < 50 ? 5 : rsi < 30 ? 4 : rsi > 70 ? 6 : 3;
            mom += pts; md.append(format("RSI14 %.0f ", rsi));
        }
        Double macdHist = tech != null ? tech.macdHistogram() : null;
        if (macdHist != null) {
            mom += macdHist > 0 ? 6 : 0; md.append(format("MACD-hist %s%.2f ", macdHist > 0 ? "+" : "", macdHist));
        }
        double r3m = ret(closes, 63), r6m = ret(closes, 126);
        if (!Double.isNaN(r3m)) {
            mom += r3m > 0 ? 6 : 0; md.append(format("3m %+.1f%% ", r3m * 100));
        }
        if (!Double.isNaN(r6m)) {
            mom += r6m > 0 ? 5 : 0; md.append(format("6m %+.1f%%", r6m * 100));
        }
        factors.add(new DirectionalBias.Factor("Momentum", mom, 25, md.toString().trim()));

        // -- Structure & setup (20): confirmed breakout / pullback-to-support / level headroom --
        int st = 0;
        StringBuilder sd = new StringBuilder();
        MarketStructure.Breakout bo = candle.breakout();
        if (bo != null && bo.broken()) {
            int pts = bo.confirmed() ? 12 : 8;
            st += pts; sd.append(format("breakout %s above %.2f (+%.1f%%, %.1fx vol) ",
                    bo.confirmed() ? "confirmed" : "unconfirmed", bo.level(), bo.magnitudePct(), bo.relVolume()));
        }
        MarketStructure.Pullback pb = candle.pullback();
        if (pb != null && pb.present()) {
            int pts = pb.reversalEvidence() ? 8 : 5;
            st += pts; sd.append(format("pullback to %s %.2f%s ", pb.levelKind(), pb.nearLevel(),
                    pb.reversalEvidence() ? " with reversal evidence" : ""));
        }
        double headroom = headroomPct(candle.levels(), close);
        if (candle.levels() != null && !candle.levels().isEmpty() && Double.isNaN(headroom)) {
            // in a downtrend "nothing overhead" just means price fell below every level — not strength
            boolean falling = "DOWNTREND".equals(trend(candle));
            st += falling ? 1 : 5;
            sd.append(falling ? "price below all computed levels "
                              : "no resistance overhead within ±25% (blue-sky) ");
        } else if (!Double.isNaN(headroom)) {
            int pts = headroom > 0.05 ? 5 : headroom > 0.03 ? 3 : headroom > 0.01 ? 1 : 0;
            st += pts; sd.append(format("nearest resistance %.1f%% overhead", headroom * 100));
        }
        st = Math.min(st, 20);
        factors.add(new DirectionalBias.Factor("Structure & setup", st, 20, sd.toString().trim()));

        // -- Patterns (10): net quality-weighted direction of fresh patterns, base 5 --
        double net = 0;
        int freshCount = 0;
        for (InterpretedPattern p : candle.patterns() == null ? List.<InterpretedPattern>of() : candle.patterns()) {
            if (!p.fresh()) continue;
            freshCount++;
            double signed = p.quality() * ("BULLISH".equals(p.direction()) ? 1
                    : "BEARISH".equals(p.direction()) ? -1 : 0);
            net += signed;
        }
        int pat = 5 + (int) Math.max(-5, Math.min(5, Math.round(net * 3)));
        factors.add(new DirectionalBias.Factor("Candle patterns", pat, 10,
                freshCount + " fresh patterns, net " + format("%.1f", net)));

        // -- Volume (10): accumulation ratio + liquidity floor --
        int vol = 0;
        double ratio = upDownVolumeRatio(bars, 20);
        StringBuilder vd = new StringBuilder();
        if (!Double.isNaN(ratio)) {
            vol += ratio >= 1.1 ? 6 : ratio >= 0.9 ? 3 : 1;
            vd.append(format("up/down-day volume %.2f ", ratio));
        }
        Double adv = tech != null ? tech.avgDollarVolume50() : null;
        if (adv != null && adv >= 20_000_000) { vol += 4; vd.append("liquid ($20M+ adv)"); }
        factors.add(new DirectionalBias.Factor("Volume", vol, 10, vd.toString().trim()));

        // -- Market regime (10): weights the score but never gates it --
        int reg = switch (regime) {
            case FAVORABLE -> 10;
            case UNCERTAIN -> 6;
            case UNKNOWN -> 4;
            case UNFAVORABLE -> 2;
        };
        factors.add(new DirectionalBias.Factor("Market regime", reg, 10,
                regime + " - " + (regime == MarketRegime.UNFAVORABLE ? "headwind for longs" : "")));

        int score = factors.stream().mapToInt(DirectionalBias.Factor::points).sum();
        DirectionalBias.Bias bias = score >= 62 ? DirectionalBias.Bias.BULLISH
                : score <= 38 ? DirectionalBias.Bias.BEARISH : DirectionalBias.Bias.NEUTRAL;

        for (DirectionalBias.Factor f : factors) {
            if (f.points() >= f.maxPoints() * 0.7) reasons.add(f.name() + ": " + f.detail());
            if (f.points() <= f.maxPoints() * 0.3) risks.add(f.name() + ": " + f.detail());
        }
        if (reasons.isEmpty()) reasons.add("No factor is strongly positive - evidence is mixed");
        if (risks.isEmpty()) risks.add("No dominant bearish factor");

        DirectionalBias.ExpectedRange range = null;
        Double atr = tech != null ? tech.atr14() : null;
        if (atr != null && atr > 0 && close > 0) {
            double sigma = atr * Math.sqrt(HORIZON_DAYS);
            range = new DirectionalBias.ExpectedRange(r2(close - sigma), r2(close + sigma), HORIZON_DAYS,
                    format("ATR14 %.2f x sqrt%d ~ +/-1sigma volatility band - not a price target", atr, HORIZON_DAYS));
        }
        return new DirectionalBias(score, bias, factors, reasons, risks, range, METHOD);
    }

    private static boolean above(TechnicalSnapshot t, String field) {
        if (t == null || t.lastClose() == null) return false;
        Double ma = switch (field) { case "smaLong" -> t.smaLong(); case "smaMid" -> t.smaMid(); default -> null; };
        return ma != null && t.lastClose() > ma;
    }

    private static boolean maCross(TechnicalSnapshot t) {
        return t != null && t.smaMid() != null && t.smaLong() != null && t.smaMid() > t.smaLong();
    }

    private static String trend(CandleReport c) { return c.trend() == null ? "UNDEFINED" : c.trend(); }

    /** Fractional distance from close to the nearest resistance level above it; NaN if none. */
    private static double headroomPct(List<MarketStructure.Level> levels, double close) {
        if (levels == null) return Double.NaN;
        double best = Double.NaN;
        for (MarketStructure.Level l : levels) {
            if (!l.isResistance() || l.price() <= close) continue;
            double d = (l.price() - close) / close;
            best = Double.isNaN(best) || d < best ? d : best;
        }
        return best;
    }

    /** Ratio of average volume on up closes vs down closes over the last {@code n} bars. */
    private static double upDownVolumeRatio(List<PriceBar> bars, int n) {
        int from = Math.max(1, bars.size() - n);
        double up = 0, dn = 0; int uc = 0, dc = 0;
        for (int i = from; i < bars.size(); i++) {
            if (bars.get(i).close() >= bars.get(i - 1).close()) { up += bars.get(i).volume(); uc++; }
            else { dn += bars.get(i).volume(); dc++; }
        }
        if (uc == 0 || dc == 0 || dn == 0) return Double.NaN;
        return (up / uc) / (dn / dc);
    }

    private static double ret(double[] c, int bars) {
        return c.length > bars ? c[c.length - 1] / c[c.length - 1 - bars] - 1 : Double.NaN;
    }

    private static double r2(double v) { return Math.round(v * 100) / 100.0; }
}
