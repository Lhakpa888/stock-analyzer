package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;

import java.util.List;
import java.util.Optional;

import static java.lang.String.format;

/** A — annual earnings growth. Reference scale: EPS CAGR 8, consistency 4, ROE 3. Uses up to the last 4 fiscal years. */
public class AnnualEarningsScorer implements CanSlimComponent {

    private static final int MAX_PERIODS = 4;
    private final ScoringProperties props;

    public AnnualEarningsScorer(ScoringProperties props) {
        this.props = props;
    }

    @Override
    public ComponentScore score(CanSlimInput in) {
        ScoreBuilder b = new ScoreBuilder("A", "Annual Earnings Growth", 15, props.getWeights().getA());
        FundamentalsSnapshot f = in.fundamentals().asOf(in.asOf());
        List<FinancialFact> all = f.annual(Metric.EPS_DILUTED);
        List<FinancialFact> eps = all.subList(Math.max(0, all.size() - MAX_PERIODS), all.size());
        int min = props.getMinAnnualPeriods();

        if (eps.size() < min) {
            b.missing(format("At least %d annual EPS periods (found %d)", min, eps.size()));
            b.missing("Annual EPS consistency");
        } else {
            b.available();
            FinancialFact first = eps.get(0);
            FinancialFact last = eps.get(eps.size() - 1);
            int years = eps.size() - 1;
            String range = format("FY%s–FY%s", fy(first), fy(last));
            if (first.value() <= 0 || last.value() <= 0) {
                b.warn(format("EPS CAGR not meaningful over %s: EPS %.2f → %.2f includes non-positive values",
                        range, first.value(), last.value()));
            } else {
                double cagr = (Math.pow(last.value() / first.value(), 1.0 / years) - 1) * 100.0;
                String ev = format("Annual EPS CAGR %+.1f%% over %s (%.2f → %.2f)", cagr, range, first.value(), last.value());
                if (cagr >= props.getAnnualEpsCagrPct()) {
                    b.award(8, ev);
                } else if (cagr >= 15) {
                    b.award(5, ev);
                } else if (cagr > 0) {
                    b.award(2, ev);
                } else {
                    b.warn(ev);
                }
            }
            int increases = 0;
            for (int i = 1; i < eps.size(); i++) {
                if (eps.get(i).value() > eps.get(i - 1).value()) {
                    increases++;
                }
            }
            if (increases == years) {
                b.award(4, format("EPS increased in each of the last %d fiscal years", years));
            } else if (increases == years - 1 && years >= 2) {
                b.award(2, format("EPS increased in %d of the last %d fiscal years", increases, years));
            } else {
                b.warn(format("EPS increased in only %d of the last %d fiscal years", increases, years));
            }
        }

        List<FinancialFact> ni = f.annual(Metric.NET_INCOME);
        if (ni.isEmpty()) {
            b.missing("ROE (requires annual net income and stockholders' equity)");
        } else {
            FinancialFact lastNi = ni.get(ni.size() - 1);
            Optional<FinancialFact> eq = f.instantAtOrBefore(Metric.STOCKHOLDERS_EQUITY, lastNi.periodEnd());
            if (eq.isEmpty() || eq.get().value() <= 0) {
                b.missing("ROE (stockholders' equity unavailable or non-positive)");
            } else {
                b.available();
                double roe = lastNi.value() / eq.get().value() * 100.0;
                String ev = format("ROE %.1f%% (net income / ending equity, FY ending %s)", roe, lastNi.periodEnd());
                if (roe >= props.getRoePct()) {
                    b.award(3, ev);
                } else {
                    b.warn(ev + format(" below %.0f%% benchmark", props.getRoePct()));
                }
            }
        }
        return b.build();
    }

    private static String fy(FinancialFact f) {
        return f.fiscalYear() != null ? String.valueOf(f.fiscalYear()) : String.valueOf(f.periodEnd().getYear());
    }
}
