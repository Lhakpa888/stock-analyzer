package com.lhakpa.stock_analyzer11102026.analysis.candle;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Swing points, trend structure, support/resistance zones, breakout and pullback detection. */
public final class MarketStructure {

    public enum Trend { UPTREND, DOWNTREND, SIDEWAYS, UNDEFINED }

    public record Swing(LocalDate date, double price, boolean isHigh, int index) { }

    public record Level(double price, boolean isResistance, int touches,
                        LocalDate firstTest, LocalDate lastTest) { }

    public record Structure(Trend trend, List<Swing> swings, String summary) { }

    public record Breakout(boolean broken, LocalDate date, double level, double close,
                           double magnitudePct, double relVolume, boolean confirmed, String reason) { }

    public record Pullback(boolean present, LocalDate date, double nearLevel, String levelKind,
                           boolean uptrend, boolean reversalEvidence, String reason) { }

    private MarketStructure() { }

    /** Pivots: a high (low) strictly greater (lower) than {@code w} bars on each side. */
    public static List<Swing> swings(List<PriceBar> bars, int w) {
        List<Swing> out = new ArrayList<>();
        for (int i = w; i < bars.size() - w; i++) {
            PriceBar b = bars.get(i);
            boolean high = true, low = true;
            for (int j = i - w; j <= i + w; j++) {
                if (j == i) {
                    continue;
                }
                if (bars.get(j).high() >= b.high()) {
                    high = false;
                }
                if (bars.get(j).low() <= b.low()) {
                    low = false;
                }
            }
            if (high) {
                out.add(new Swing(b.date(), b.high(), true, i));
            }
            if (low) {
                out.add(new Swing(b.date(), b.low(), false, i));
            }
        }
        return out;
    }

    /** Trend from the last 2 swing highs and 2 swing lows: HH+HL → up, LH+LL → down, else sideways. */
    public static Structure structure(List<PriceBar> bars, int w) {
        List<Swing> s = swings(bars, w);
        List<Swing> highs = s.stream().filter(Swing::isHigh).toList();
        List<Swing> lows = s.stream().filter(sw -> !sw.isHigh()).toList();
        if (highs.size() < 2 || lows.size() < 2) {
            return new Structure(Trend.UNDEFINED, s, "insufficient swing points for trend classification");
        }
        Swing h1 = highs.get(highs.size() - 2), h2 = highs.get(highs.size() - 1);
        Swing l1 = lows.get(lows.size() - 2), l2 = lows.get(lows.size() - 1);
        boolean hh = h2.price() > h1.price(), hl = l2.price() > l1.price();
        boolean lh = h2.price() < h1.price(), ll = l2.price() < l1.price();
        Trend t = hh && hl ? Trend.UPTREND : lh && ll ? Trend.DOWNTREND : Trend.SIDEWAYS;
        String summary = String.format(java.util.Locale.ROOT,
                "%s: highs %.2f→%.2f, lows %.2f→%.2f", t, h1.price(), h2.price(), l1.price(), l2.price());
        return new Structure(t, s, summary);
    }

    /**
     * Support/resistance zones from clustered swing prices within tolerance of the last close.
     * All swings are clustered first; the {@code maxLevels} most recently tested zones are kept
     * (ties → more touches), so long histories don't crowd out current levels.
     * tolerance = fraction of the level price (e.g. 0.015 = 1.5%).
     */
    public static List<Level> levels(List<PriceBar> bars, int w, double tolerancePct, int maxLevels) {
        List<Swing> s = swings(bars, w);
        List<Level> out = new ArrayList<>();
        List<Swing> pending = new ArrayList<>(s);
        pending.sort(Comparator.comparing(Swing::date));
        while (!pending.isEmpty()) {
            // cluster swings whose price is within tolerance of the cluster's running mean
            Swing seed = pending.get(0);
            List<Swing> cluster = new ArrayList<>(List.of(seed));
            pending.remove(0);
            double mean = seed.price();
            for (int i = pending.size() - 1; i >= 0; i--) {
                if (Math.abs(pending.get(i).price() - mean) / mean <= tolerancePct) {
                    cluster.add(pending.get(i));
                    mean = cluster.stream().mapToDouble(Swing::price).average().orElse(mean);
                    pending.remove(i);
                }
            }
            double price = cluster.stream().mapToDouble(Swing::price).average().orElse(mean);
            double lastClose = bars.get(bars.size() - 1).close();
            boolean resistance = price > lastClose;
            out.add(new Level(price, resistance, cluster.size(),
                    cluster.stream().map(Swing::date).min(LocalDate::compareTo).orElse(null),
                    cluster.stream().map(Swing::date).max(LocalDate::compareTo).orElse(null)));
        }
        out.sort(Comparator.comparing(Level::lastTest).reversed()
                .thenComparing(Comparator.comparingInt(Level::touches).reversed()));
        List<Level> kept = new ArrayList<>(out.subList(0, Math.min(out.size(), Math.max(0, maxLevels))));
        kept.sort(Comparator.comparing(Level::price));
        return kept;
    }

    /**
     * Breakout: last completed close above the nearest resistance level by ≥ minMovePct of the level,
     * optionally with volume ≥ relVolMin × the 14-bar average. Confirmation = completed close
     * (stored bars are completed sessions) plus magnitude + volume evidence.
     */
    public static Breakout breakout(List<PriceBar> bars, List<Level> levels, double minMovePct,
                                    double relVolMin) {
        if (bars.isEmpty() || levels.isEmpty()) {
            return new Breakout(false, null, 0, 0, 0, 0, false, "no levels computed");
        }
        PriceBar last = bars.get(bars.size() - 1);
        double prevClose = bars.size() > 1 ? bars.get(bars.size() - 2).close() : last.open();
        // Overhead resistance = levels above the previous close; prefer multi-touch levels —
        // they are the resistance the market actually respected, not a level price already sits above.
        List<Level> overhead = levels.stream().filter(l -> l.price() > prevClose).toList();
        List<Level> significant = overhead.stream().filter(l -> l.touches() >= 2).toList();
        List<Level> candidates = significant.isEmpty() ? overhead : significant;
        Level nearest = candidates.stream()
                .min(Comparator.comparingDouble(Level::price)).orElse(null);
        if (nearest == null) {
            return new Breakout(false, last.date(), 0, last.close(), 0, 0, false,
                    "no overhead resistance level");
        }
        double magPct = (last.close() - nearest.price()) / nearest.price() * 100;
        double avgVol = CandleMetrics.avgVolume(bars, bars.size() - 1, CandlePatterns.BASELINE);
        double relVol = avgVol > 0 ? last.volume() / avgVol : 0;
        boolean broke = last.close() > nearest.price() * (1 + minMovePct / 100);
        boolean volOk = relVolMin <= 0 || relVol >= relVolMin;
        String reason = String.format(java.util.Locale.ROOT,
                "close %.2f vs resistance %.2f (%+.2f%%), relVol %.1f×%s",
                last.close(), nearest.price(), magPct, relVol, volOk ? "" : " — volume unconfirmed");
        return new Breakout(broke, last.date(), nearest.price(), last.close(), magPct, relVol,
                broke && volOk, reason);
    }

    /**
     * Pullback: uptrend + last close within tolerance of SMA20/50 or a former-resistance level,
     * with a bullish reversal-shaped bar as optional confirmation evidence.
     */
    public static Pullback pullback(List<PriceBar> bars, Trend trend, double sma20, double sma50,
                                    List<Level> levels, double tolerancePct) {
        if (bars.isEmpty()) {
            return new Pullback(false, null, 0, null, false, false, "no bars");
        }
        PriceBar last = bars.get(bars.size() - 1);
        boolean up = trend == Trend.UPTREND;
        String kind = null;
        double near = 0;
        if (sma20 > 0 && Math.abs(last.close() - sma20) / sma20 <= tolerancePct) {
            kind = "SMA20";
            near = sma20;
        } else if (sma50 > 0 && Math.abs(last.close() - sma50) / sma50 <= tolerancePct) {
            kind = "SMA50";
            near = sma50;
        } else {
            for (Level l : levels) {
                if (!l.isResistance() && Math.abs(last.close() - l.price()) / l.price() <= tolerancePct) {
                    kind = "support";
                    near = l.price();
                    break;
                }
            }
        }
        if (kind == null) {
            return new Pullback(false, last.date(), 0, null, up, false,
                    "price not near MA/support within " + (tolerancePct * 100) + "%");
        }
        CandleMetrics c = CandleMetrics.of(last);
        boolean reversal = c.direction() == CandleMetrics.Direction.BULLISH
                && c.closePosition() >= 0.6 && c.lowerShadow() >= c.body();
        String reason = String.format(java.util.Locale.ROOT,
                "close %.2f near %s %.2f (%.1f%% away); %s", last.close(), kind, near,
                Math.abs(last.close() - near) / near * 100,
                reversal ? "bullish reversal bar present" : "no bullish reversal confirmation yet");
        return new Pullback(true, last.date(), near, kind, up, reversal, reason);
    }

    /** Simple SMA of close over the last n bars; 0 when insufficient data. */
    public static double sma(List<PriceBar> bars, int n) {
        if (bars.size() < n) {
            return 0;
        }
        double sum = 0;
        for (int i = bars.size() - n; i < bars.size(); i++) {
            sum += bars.get(i).close();
        }
        return sum / n;
    }
}
