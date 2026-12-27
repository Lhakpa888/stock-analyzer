package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;

import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static java.lang.String.format;

/** C — current quarterly earnings. Reference scale: EPS growth 12, revenue growth 4, acceleration 4. */
public class CurrentEarningsScorer implements CanSlimComponent {

    private final ScoringProperties props;

    public CurrentEarningsScorer(ScoringProperties props) {
        this.props = props;
    }

    @Override
    public ComponentScore score(CanSlimInput in) {
        ScoreBuilder b = new ScoreBuilder("C", "Current Quarterly Earnings", 20, props.getWeights().getC());
        FundamentalsSnapshot f = in.fundamentals().asOf(in.asOf());
        List<FinancialFact> eps = f.quarterly(Metric.EPS_DILUTED);
        if (eps.isEmpty()) {
            b.missing("Latest quarterly EPS");
            b.missing("Quarterly revenue");
            b.missing("EPS acceleration");
            return b.build();
        }
        FinancialFact latest = eps.get(eps.size() - 1);
        b.available();
        long age = ChronoUnit.DAYS.between(latest.periodEnd(), in.asOf());
        if (age > props.getFilingStaleDays()) {
            b.warn(format("Latest quarterly EPS (period ending %s) is stale: %d days old", latest.periodEnd(), age));
        }
        if (latest.derived()) {
            b.warn("Latest quarterly EPS is derived (fiscal year minus three quarters), not directly reported");
        }

        Optional<Double> growth = yoyGrowth(f, latest, b, "EPS");
        double threshold = props.getQuarterlyEpsGrowthPct();
        growth.ifPresent(g -> {
            String ev = format("Quarterly EPS %.2f vs %.2f a year earlier: %+.1f%% YoY (period ending %s, filed %s)",
                    latest.value(), f.sameQuarterPriorYear(latest).orElseThrow().value(), g, latest.periodEnd(),
                    latest.filed());
            if (g >= threshold) {
                b.award(12, ev + format(" ≥ %.0f%% threshold", threshold));
            } else if (g >= threshold / 2) {
                b.award(6, ev + format(" (below %.0f%% threshold)", threshold));
            } else if (g > 0) {
                b.award(3, ev + " (modest growth)");
            } else {
                b.warn(ev);
            }
        });

        List<FinancialFact> rev = f.quarterly(Metric.REVENUE);
        if (rev.isEmpty()) {
            b.missing("Quarterly revenue");
        } else {
            FinancialFact latestRev = rev.get(rev.size() - 1);
            b.available();
            yoyGrowth(f, latestRev, b, "revenue").ifPresent(g -> {
                String ev = format("Quarterly revenue %+.1f%% YoY (period ending %s)", g, latestRev.periodEnd());
                if (g >= props.getQuarterlyRevenueGrowthPct()) {
                    b.award(4, ev);
                } else if (g > 0) {
                    b.award(2, ev);
                } else {
                    b.warn(ev);
                }
            });
        }

        if (eps.size() >= 2 && growth.isPresent()) {
            FinancialFact previous = eps.get(eps.size() - 2);
            Optional<FinancialFact> prevPrior = f.sameQuarterPriorYear(previous);
            if (prevPrior.isPresent() && prevPrior.get().value() > 0) {
                double prevGrowth = (previous.value() / prevPrior.get().value() - 1) * 100.0;
                if (growth.get() > prevGrowth) {
                    b.award(4, format("EPS growth accelerated from %+.1f%% to %+.1f%%", prevGrowth, growth.get()));
                } else {
                    b.warn(format("EPS growth decelerated from %+.1f%% to %+.1f%%", prevGrowth, growth.get()));
                }
            } else {
                b.missing("EPS acceleration (needs prior quarter's year-ago comparator)");
            }
        } else {
            b.missing("EPS acceleration (needs prior quarter's year-ago comparator)");
        }
        b.noSource("Earnings surprise vs consensus (no licensed estimates provider)");
        return b.build();
    }

    private static Optional<Double> yoyGrowth(FundamentalsSnapshot f, FinancialFact latest, ScoreBuilder b, String label) {
        Optional<FinancialFact> prior = f.sameQuarterPriorYear(latest);
        if (prior.isEmpty()) {
            b.missing(label + " for same quarter prior year");
            return Optional.empty();
        }
        if (prior.get().value() <= 0) {
            b.warn(format("YoY %s growth not meaningful: prior-year value %.2f is non-positive (current %.2f)",
                    label, prior.get().value(), latest.value()));
            return Optional.empty();
        }
        return Optional.of((latest.value() / prior.get().value() - 1) * 100.0);
    }
}
