package com.lhakpa.stock_analyzer11102026.provider.demo;

import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.PeriodType;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.provider.FundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;

/**
 * Synthetic calendar-year fundamentals: 20 quarters of EPS and revenue compounding at the profile growth rate,
 * with optional acceleration in the latest two quarters. 10-Q filed 35 days and 10-K 60 days after period end;
 * only facts filed on or before today are returned.
 */
public class DemoFundamentalsProvider implements FundamentalsProvider {

    private static final int QUARTERS = 20;
    private final Clock clock;

    public DemoFundamentalsProvider(Clock clock) {
        this.clock = clock;
    }

    @Override
    public FundamentalsSnapshot fundamentals(String ticker) {
        String t = ticker.toUpperCase();
        DemoProfiles.Fundamentals p = DemoProfiles.FUNDAMENTALS.get(t);
        if (p == null) {
            throw new TickerNotFoundException(t, "Demo (synthetic)");
        }
        LocalDate today = LocalDate.now(clock);
        LocalDate lastQuarterEnd = quarterEndOnOrBefore(today);
        while (lastQuarterEnd.plusDays(35).isAfter(today)) {
            lastQuarterEnd = quarterEndOnOrBefore(lastQuarterEnd.minusDays(1));
        }

        List<FinancialFact> facts = new ArrayList<>();
        double[] eps = new double[QUARTERS];
        double[] rev = new double[QUARTERS];
        LocalDate[] ends = new LocalDate[QUARTERS];
        for (int i = 0; i < QUARTERS; i++) {
            int ago = QUARTERS - 1 - i;
            ends[i] = lastQuarterEnd.withDayOfMonth(1).minusMonths(3L * ago).with(TemporalAdjusters.lastDayOfMonth());
            double years = -ago / 4.0;
            double accel = ago < 2 ? 1 + p.recentAcceleration() * (2 - ago) / 2.0 : 1;
            eps[i] = round(p.annualEps() / 4 * Math.pow(1 + p.annualEpsGrowth(), years) * accel);
            rev[i] = Math.round(p.annualRevenue() / 4 * Math.pow(1 + p.revenueGrowth(), years));
            LocalDate start = ends[i].minusMonths(3).with(TemporalAdjusters.lastDayOfMonth()).plusDays(1);
            boolean q4 = ends[i].getMonthValue() == 12;
            LocalDate filed = ends[i].plusDays(q4 ? 60 : 35);
            String form = q4 ? "10-K" : "10-Q";
            String fp = "Q" + ((ends[i].getMonthValue() - 1) / 3 + 1);
            facts.add(new FinancialFact(Metric.EPS_DILUTED, PeriodType.QUARTER, start, ends[i], ends[i].getYear(), fp,
                    eps[i], filed, form, false));
            facts.add(new FinancialFact(Metric.REVENUE, PeriodType.QUARTER, start, ends[i], ends[i].getYear(), fp,
                    rev[i], filed, form, false));
        }
        for (int i = 3; i < QUARTERS; i++) {
            if (ends[i].getMonthValue() != 12) {
                continue;
            }
            double annualEps = round(eps[i] + eps[i - 1] + eps[i - 2] + eps[i - 3]);
            LocalDate end = ends[i];
            LocalDate start = end.minusYears(1).plusDays(1);
            LocalDate filed = end.plusDays(60);
            int fy = end.getYear();
            facts.add(new FinancialFact(Metric.EPS_DILUTED, PeriodType.ANNUAL, start, end, fy, "FY", annualEps, filed, "10-K", false));
            facts.add(new FinancialFact(Metric.REVENUE, PeriodType.ANNUAL, start, end, fy, "FY",
                    rev[i] + rev[i - 1] + rev[i - 2] + rev[i - 3], filed, "10-K", false));
            facts.add(new FinancialFact(Metric.NET_INCOME, PeriodType.ANNUAL, start, end, fy, "FY",
                    Math.round(annualEps * p.shares()), filed, "10-K", false));
            double yearsAgo = (ends[QUARTERS - 1].getYear() - fy);
            facts.add(new FinancialFact(Metric.STOCKHOLDERS_EQUITY, PeriodType.INSTANT, null, end, fy, "FY",
                    Math.round(p.equity() / Math.pow(1.08, yearsAgo)), filed, "10-K", false));
        }
        facts.add(new FinancialFact(Metric.SHARES_OUTSTANDING, PeriodType.INSTANT, null, lastQuarterEnd.plusDays(20),
                null, null, p.shares(), lastQuarterEnd.plusDays(35), "10-Q", false));

        List<FinancialFact> visible = facts.stream().filter(f -> !f.filed().isAfter(today)).toList();
        LocalDate latestFiled = visible.stream().map(FinancialFact::filed).max(LocalDate::compareTo).orElse(null);
        return new FundamentalsSnapshot(t, p.name(), visible, new DataSourceInfo(DemoProfiles.SOURCE, clock.instant(),
                latestFiled, true, "Illustrative fundamentals generated from growth assumptions"));
    }

    static LocalDate quarterEndOnOrBefore(LocalDate d) {
        int qEndMonth = ((d.getMonthValue() - 1) / 3) * 3 + 3;
        LocalDate end = LocalDate.of(d.getYear(), qEndMonth, 1).with(TemporalAdjusters.lastDayOfMonth());
        return end.isAfter(d) ? end.minusMonths(3).with(TemporalAdjusters.lastDayOfMonth()) : end;
    }

    private static double round(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    @Override
    public String name() {
        return "Demo (synthetic)";
    }
}
