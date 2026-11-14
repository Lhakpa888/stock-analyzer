package com.lhakpa.stock_analyzer11102026.analysis.market;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Point-in-time breadth from stored daily bars. Only bars dated on or before {@code asOf} are used.
 * <ul>
 *   <li>A symbol is measured only if it has a bar exactly on {@code asOf}; otherwise it is listed as excluded.</li>
 *   <li>Advance/decline: close vs. prior close (needs 2 bars).</li>
 *   <li>Above SMA50 / SMA200: close strictly above the simple average including today (needs 50 / 200 bars).</li>
 *   <li>New 52-week high/low: today's high (low) strictly beyond the prior 251 sessions (needs 252 bars).</li>
 * </ul>
 */
public class MarketBreadthCalculator {

    private static final int YEAR = 252;

    public MarketBreadth compute(Map<String, List<PriceBar>> universe, LocalDate asOf, String label) {
        LocalDate date = asOf != null ? asOf : universe.values().stream()
                .filter(l -> !l.isEmpty()).map(l -> l.get(l.size() - 1).date())
                .max(LocalDate::compareTo).orElse(null);
        List<String> excluded = new ArrayList<>();
        int measured = 0, adv = 0, dec = 0, unch = 0, e50 = 0, a50 = 0, e200 = 0, a200 = 0, eHl = 0, hi = 0, lo = 0;

        for (Map.Entry<String, List<PriceBar>> e : new TreeMap<>(universe).entrySet()) {
            List<PriceBar> bars = upTo(e.getValue(), date);
            if (date == null || bars.isEmpty() || !bars.get(bars.size() - 1).date().equals(date)) {
                excluded.add(e.getKey());
                continue;
            }
            measured++;
            int n = bars.size();
            double close = bars.get(n - 1).close();
            if (n >= 2) {
                double prev = bars.get(n - 2).close();
                if (close > prev) {
                    adv++;
                } else if (close < prev) {
                    dec++;
                } else {
                    unch++;
                }
            }
            if (n >= 50) {
                e50++;
                a50 += close > sma(bars, 50) ? 1 : 0;
            }
            if (n >= 200) {
                e200++;
                a200 += close > sma(bars, 200) ? 1 : 0;
            }
            if (n >= YEAR) {
                eHl++;
                double priorHigh = Double.NEGATIVE_INFINITY, priorLow = Double.POSITIVE_INFINITY;
                for (int i = n - YEAR; i < n - 1; i++) {
                    priorHigh = Math.max(priorHigh, bars.get(i).high());
                    priorLow = Math.min(priorLow, bars.get(i).low());
                }
                hi += bars.get(n - 1).high() > priorHigh ? 1 : 0;
                lo += bars.get(n - 1).low() < priorLow ? 1 : 0;
            }
        }
        List<String> notes = new ArrayList<>();
        if (!excluded.isEmpty()) {
            notes.add(excluded.size() + " symbol(s) had no bar on " + date + " and were excluded");
        }
        return new MarketBreadth(date, label, universe.size(), measured, excluded, adv, dec, unch,
                dec == 0 ? null : (double) adv / dec,
                e50, pct(a50, e50), e200, pct(a200, e200), eHl, hi, lo, notes);
    }

    private static List<PriceBar> upTo(List<PriceBar> bars, LocalDate date) {
        if (date == null) {
            return List.of();
        }
        int end = bars.size();
        while (end > 0 && bars.get(end - 1).date().isAfter(date)) {
            end--;
        }
        return bars.subList(0, end);
    }

    private static double sma(List<PriceBar> bars, int window) {
        double sum = 0;
        for (int i = bars.size() - window; i < bars.size(); i++) {
            sum += bars.get(i).close();
        }
        return sum / window;
    }

    private static Double pct(int count, int denominator) {
        return denominator == 0 ? null : 100.0 * count / denominator;
    }
}
