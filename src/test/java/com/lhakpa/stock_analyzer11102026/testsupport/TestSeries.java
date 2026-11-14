package com.lhakpa.stock_analyzer11102026.testsupport;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Deterministic price-series builders for tests. */
public final class TestSeries {

    public static final LocalDate START = LocalDate.of(2025, 1, 6);

    private TestSeries() {
    }

    public static LocalDate nextWeekday(LocalDate d) {
        LocalDate n = d.plusDays(1);
        while (n.getDayOfWeek() == DayOfWeek.SATURDAY || n.getDayOfWeek() == DayOfWeek.SUNDAY) {
            n = n.plusDays(1);
        }
        return n;
    }

    /** Geometric trend: each close = previous * (1 + dailyPct/100); high/low ±0.5% around open/close. */
    public static PriceSeries trend(String symbol, int n, double start, double dailyPct, long volume) {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = START;
        double prev = start;
        for (int i = 0; i < n; i++) {
            double close = i == 0 ? start : prev * (1 + dailyPct / 100.0);
            double open = prev;
            bars.add(new PriceBar(d, open, Math.max(open, close) * 1.005, Math.min(open, close) * 0.995, close, volume));
            prev = close;
            d = nextWeekday(d);
        }
        return new PriceSeries(symbol, Timeframe.DAILY, bars, null);
    }

    /** Sideways series alternating closes of 100 and 100.5, range ±0.5. */
    public static PriceSeries flat(String symbol, int n, long volume) {
        List<PriceBar> bars = new ArrayList<>();
        LocalDate d = START;
        for (int i = 0; i < n; i++) {
            double close = i % 2 == 0 ? 100.0 : 100.5;
            bars.add(new PriceBar(d, close, close + 0.5, close - 0.5, close, volume));
            d = nextWeekday(d);
        }
        return new PriceSeries(symbol, Timeframe.DAILY, bars, null);
    }

    public static PriceSeries append(PriceSeries s, double open, double high, double low, double close, long volume) {
        List<PriceBar> bars = new ArrayList<>(s.bars());
        bars.add(new PriceBar(nextWeekday(s.last().date()), open, high, low, close, volume));
        return new PriceSeries(s.symbol(), s.timeframe(), bars, s.source());
    }

    /** Appends {@code days} bars where every close falls {@code pct}% on volume higher than the previous bar. */
    public static PriceSeries appendDistribution(PriceSeries s, int days, double pct) {
        PriceSeries r = s;
        for (int i = 0; i < days; i++) {
            PriceBar last = r.last();
            double close = last.close() * (1 - pct / 100.0);
            r = append(r, last.close(), last.close() * 1.001, close * 0.999, close, last.volume() + 1000);
        }
        return r;
    }
}
