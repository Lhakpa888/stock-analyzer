package com.lhakpa.stock_analyzer11102026.provider.support;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static java.lang.String.format;

/** Removes invalid bars and flags stale data and suspected unadjusted splits. Never alters valid values. */
public class DataQualityValidator {

    private static final double[] SPLIT_RATIOS = {2, 3, 4, 5, 10, 1.5};

    private final ScoringProperties props;

    public DataQualityValidator(ScoringProperties props) {
        this.props = props;
    }

    public record Result(PriceSeries series, List<String> warnings, boolean stale) {
        public Result {
            warnings = List.copyOf(warnings);
        }
    }

    public Result validate(PriceSeries series, LocalDate today) {
        List<String> warnings = new ArrayList<>();
        if (series.isEmpty()) {
            warnings.add("No price bars returned for " + series.symbol());
            return new Result(series, warnings, true);
        }
        List<PriceBar> valid = series.bars().stream().filter(PriceBar::isValid).toList();
        int dropped = series.size() - valid.size();
        if (dropped > 0) {
            warnings.add(format("Dropped %d invalid bar(s) (non-positive prices, high < low, or negative volume)", dropped));
        }
        PriceSeries cleaned = new PriceSeries(series.symbol(), series.timeframe(), valid, series.source());
        if (cleaned.isEmpty()) {
            warnings.add("No valid price bars remain for " + series.symbol());
            return new Result(cleaned, warnings, true);
        }

        for (int i = 1; i < valid.size(); i++) {
            double ratio = valid.get(i - 1).close() / valid.get(i).close();
            for (double r : SPLIT_RATIOS) {
                if (Math.abs(ratio - r) / r < 0.05 || Math.abs(1 / ratio - r) / r < 0.05) {
                    String label = ratio > 1 ? fmt(r) + ":1" : "1:" + fmt(r);
                    warnings.add(format("Possible unadjusted %s split on %s (close %.2f → %.2f); verify price adjustment",
                            label, valid.get(i).date(), valid.get(i - 1).close(), valid.get(i).close()));
                    break;
                }
            }
        }
        long zeroVolume = valid.stream().filter(b -> b.volume() == 0).count();
        if (zeroVolume > 0) {
            warnings.add(zeroVolume + " bar(s) with zero volume");
        }

        int lag = businessDaysBetween(cleaned.last().date(), today);
        boolean stale = lag > props.getStaleDataDays();
        if (stale) {
            warnings.add(format("Price data is stale: last bar %s is %d business days old", cleaned.last().date(), lag));
        }
        return new Result(cleaned, warnings, stale);
    }

    private static String fmt(double r) {
        return r == Math.floor(r) ? String.valueOf((int) r) : String.valueOf(r);
    }

    static int businessDaysBetween(LocalDate from, LocalDate to) {
        int days = 0;
        for (LocalDate d = from.plusDays(1); !d.isAfter(to); d = d.plusDays(1)) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                days++;
            }
        }
        return days;
    }
}
