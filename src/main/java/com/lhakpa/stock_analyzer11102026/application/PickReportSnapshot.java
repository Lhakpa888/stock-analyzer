package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.analysis.technical.Indicators;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What a scan saw for one pick, saved as JSON so opening the report never re-runs the analysis.
 * Values the scan did not have stay null or empty; nothing is filled in.
 *
 * @param bars      the last {@value #BARS} daily bars the scan analyzed
 * @param smaShort  moving averages over the full loaded history, aligned index-by-index with {@code bars}
 * @param benchmark the first benchmark's close on each of {@code bars}' dates (null close when it has none)
 * @param quarters  up to {@value #QUARTERS} most recent quarters, only figures filed on or before the scan date
 */
public record PickReportSnapshot(Long scanRunId, String ticker, LocalDate scanDate, AnalysisReport report,
                                 List<PriceBar> bars, int maShortPeriod, int maMidPeriod, int maLongPeriod,
                                 List<Double> smaShort, List<Double> smaMid, List<Double> smaLong,
                                 String benchmarkSymbol, List<BenchmarkClose> benchmark, List<Quarter> quarters) {

    public static final int BARS = 300;
    public static final int QUARTERS = 8;

    public record BenchmarkClose(LocalDate date, Double close) {
    }

    public record Quarter(LocalDate periodEnd, LocalDate filed, Double eps, Double revenue) {
    }

    public static PickReportSnapshot of(Long scanRunId, LocalDate scanDate, AnalysisService.Analysis a) {
        PriceSeries daily = a.daily();
        int from = Math.max(0, daily.bars().size() - BARS);
        List<PriceBar> bars = List.copyOf(daily.bars().subList(from, daily.bars().size()));
        double[] closes = daily.closes();
        Timeframe tf = Timeframe.DAILY;

        List<BenchmarkClose> bench = List.of();
        PriceSeries b = a.benchmark();
        if (b != null && !b.isEmpty()) {
            Map<LocalDate, Double> byDate = new HashMap<>();
            b.bars().forEach(bar -> byDate.put(bar.date(), bar.close()));
            bench = bars.stream().map(bar -> new BenchmarkClose(bar.date(), byDate.get(bar.date()))).toList();
        }
        return new PickReportSnapshot(scanRunId, a.report().ticker(), scanDate, a.report(), bars,
                tf.maShort(), tf.maMid(), tf.maLong(),
                tail(Indicators.sma(closes, tf.maShort()), from), tail(Indicators.sma(closes, tf.maMid()), from),
                tail(Indicators.sma(closes, tf.maLong()), from),
                b == null || b.isEmpty() ? null : b.symbol(), bench, quarters(a.fundamentals(), scanDate));
    }

    /** Most recent quarters (oldest first) with diluted EPS and revenue as filed by {@code scanDate}. */
    static List<Quarter> quarters(FundamentalsSnapshot fundamentals, LocalDate scanDate) {
        if (fundamentals == null) {
            return List.of();
        }
        FundamentalsSnapshot filed = fundamentals.asOf(scanDate);
        TreeMap<LocalDate, FinancialFact[]> byEnd = new TreeMap<>();
        for (FinancialFact f : filed.quarterly(FinancialFact.Metric.EPS_DILUTED)) {
            byEnd.computeIfAbsent(f.periodEnd(), k -> new FinancialFact[2])[0] = f;
        }
        for (FinancialFact f : filed.quarterly(FinancialFact.Metric.REVENUE)) {
            byEnd.computeIfAbsent(f.periodEnd(), k -> new FinancialFact[2])[1] = f;
        }
        List<Quarter> out = new ArrayList<>();
        byEnd.descendingMap().entrySet().stream().limit(QUARTERS).forEach(e -> {
            FinancialFact eps = e.getValue()[0];
            FinancialFact rev = e.getValue()[1];
            LocalDate filedOn = latest(eps == null ? null : eps.filed(), rev == null ? null : rev.filed());
            out.add(0, new Quarter(e.getKey(), filedOn, eps == null ? null : eps.value(),
                    rev == null ? null : rev.value()));
        });
        return out;
    }

    private static LocalDate latest(LocalDate a, LocalDate b) {
        if (a == null) {
            return b;
        }
        return b == null || a.isAfter(b) ? a : b;
    }

    private static List<Double> tail(double[] v, int from) {
        return Arrays.stream(v, from, v.length)
                .mapToObj(d -> Double.isFinite(d) ? Math.round(d * 100.0) / 100.0 : null).toList();
    }
}
