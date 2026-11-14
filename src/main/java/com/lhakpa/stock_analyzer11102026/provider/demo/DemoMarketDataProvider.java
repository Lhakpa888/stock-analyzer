package com.lhakpa.stock_analyzer11102026.provider.demo;

import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.provider.MarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Seeded geometric random walk on weekdays from a fixed epoch (no exchange holidays). Deterministic for a given
 * end date. The whole path is scaled so the last close equals the profile's price level.
 */
public class DemoMarketDataProvider implements MarketDataProvider {

    private static final LocalDate EPOCH = LocalDate.of(2019, 1, 2);
    private final Clock clock;

    public DemoMarketDataProvider(Clock clock) {
        this.clock = clock;
    }

    @Override
    public PriceSeries dailyBars(String symbol, LocalDate from, LocalDate to) {
        String sym = symbol.toUpperCase();
        DemoProfiles.Price p = DemoProfiles.PRICES.get(sym);
        if (p == null) {
            throw new TickerNotFoundException(sym, name());
        }
        LocalDate today = LocalDate.now(clock);
        LocalDate end = to.isAfter(today) ? today : to;
        Random rnd = new Random(p.seed());
        double drift = p.dailyDriftPct() / 100.0;
        double vol = p.dailyVolPct() / 100.0;

        List<double[]> raw = new ArrayList<>();
        List<LocalDate> dates = new ArrayList<>();
        double close = 100;
        for (LocalDate d = EPOCH; !d.isAfter(end); d = d.plusDays(1)) {
            if (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) {
                continue;
            }
            double z = rnd.nextGaussian();
            double ret = drift + vol * z;
            double open = close * (1 + vol * 0.2 * rnd.nextGaussian());
            double newClose = close * Math.exp(ret);
            double high = Math.max(open, newClose) * (1 + Math.abs(rnd.nextGaussian()) * vol * 0.4);
            double low = Math.min(open, newClose) * (1 - Math.abs(rnd.nextGaussian()) * vol * 0.4);
            double volume = p.baseVolume() * (0.7 + 0.6 * rnd.nextDouble()) * (1 + 0.35 * Math.abs(z));
            raw.add(new double[]{open, high, low, newClose, volume});
            dates.add(d);
            close = newClose;
        }
        double scale = raw.isEmpty() ? 1 : p.lastPrice() / raw.get(raw.size() - 1)[3];
        List<PriceBar> bars = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            if (dates.get(i).isBefore(from)) {
                continue;
            }
            double[] r = raw.get(i);
            bars.add(new PriceBar(dates.get(i), round(r[0] * scale), round(r[1] * scale), round(r[2] * scale),
                    round(r[3] * scale), (long) r[4]));
        }
        LocalDate asOf = bars.isEmpty() ? null : bars.get(bars.size() - 1).date();
        return new PriceSeries(sym, Timeframe.DAILY, bars,
                new DataSourceInfo(DemoProfiles.SOURCE, clock.instant(), asOf, true,
                        "Seeded random walk; does not represent real prices for " + sym));
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    @Override
    public String name() {
        return "Demo (synthetic)";
    }
}
