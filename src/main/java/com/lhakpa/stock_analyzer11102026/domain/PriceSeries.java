package com.lhakpa.stock_analyzer11102026.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Chronologically ordered (oldest first) price bars for one symbol. */
public record PriceSeries(String symbol, Timeframe timeframe, List<PriceBar> bars, DataSourceInfo source) {

    public PriceSeries {
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(timeframe, "timeframe");
        bars = List.copyOf(bars);
        for (int i = 1; i < bars.size(); i++) {
            if (!bars.get(i).date().isAfter(bars.get(i - 1).date())) {
                throw new IllegalArgumentException("Bars must be strictly ascending by date for " + symbol);
            }
        }
    }

    public int size() { return bars.size(); }

    public boolean isEmpty() { return bars.isEmpty(); }

    public PriceBar last() { return bars.get(bars.size() - 1); }

    public double[] closes() { return bars.stream().mapToDouble(PriceBar::close).toArray(); }

    public double[] highs() { return bars.stream().mapToDouble(PriceBar::high).toArray(); }

    public double[] lows() { return bars.stream().mapToDouble(PriceBar::low).toArray(); }

    public double[] volumes() { return bars.stream().mapToDouble(PriceBar::volume).toArray(); }

    /** Bars dated on or before {@code date}; used to guarantee no look-ahead. */
    public PriceSeries upTo(LocalDate date) {
        return new PriceSeries(symbol, timeframe, bars.stream().filter(b -> !b.date().isAfter(date)).toList(), source);
    }

    /** Aggregates daily bars into weeks (Mon–Sun). The weekly bar is dated on the last trading day of the week. */
    public PriceSeries toWeekly() {
        if (timeframe == Timeframe.WEEKLY) {
            return this;
        }
        List<PriceBar> weekly = new ArrayList<>();
        LocalDate currentWeek = null;
        PriceBar acc = null;
        for (PriceBar b : bars) {
            LocalDate week = b.date().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            if (!week.equals(currentWeek)) {
                if (acc != null) {
                    weekly.add(acc);
                }
                currentWeek = week;
                acc = b;
            } else {
                acc = new PriceBar(b.date(), acc.open(), Math.max(acc.high(), b.high()), Math.min(acc.low(), b.low()),
                        b.close(), acc.volume() + b.volume());
            }
        }
        if (acc != null) {
            weekly.add(acc);
        }
        return new PriceSeries(symbol, Timeframe.WEEKLY, weekly, source);
    }
}
