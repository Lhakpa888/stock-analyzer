package com.lhakpa.stock_analyzer11102026.analysis.health;

import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult.BalanceSheetType;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult.ComponentStatus;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult.HealthComponent;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult.HealthMetric;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult.Rating;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult.Valuation;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static java.lang.String.format;

/**
 * Financial Health Score (0–100), separate from CAN SLIM. Methodology {@value #VERSION}:
 * <table>
 *   <tr><th>Component</th><th>Max</th><th>Rule (latest filed values only)</th></tr>
 *   <tr><td>LEVERAGE</td><td>25</td><td>long-term debt / equity: ≤0.5→25, ≤1→18, ≤2→10, else 3; negative equity→0</td></tr>
 *   <tr><td>LIQUIDITY</td><td>20</td><td>current ratio: ≥2→20, ≥1.5→16, ≥1→10, else 3</td></tr>
 *   <tr><td>PROFITABILITY</td><td>15</td><td>annual operating margin: ≥20%→15, ≥10%→10, ≥0→5, else 0</td></tr>
 *   <tr><td>RETURN_ON_EQUITY</td><td>10</td><td>annual net income / equity: ≥15%→10, ≥8%→6, &gt;0→3, else 0</td></tr>
 *   <tr><td>CASH_FLOW</td><td>20</td><td>FCF = OCF − capex &gt; 0 →10; FCF / net income ≥0.8→+10, ≥0.5→+5;
 *       net loss with positive FCF→+5</td></tr>
 *   <tr><td>INTEREST_COVERAGE</td><td>10</td><td>operating income / interest expense: ≥8→10, ≥3→6, ≥1.5→3, else 0</td></tr>
 * </table>
 * Unclassified balance sheets (no current assets/liabilities, typical of banks and insurers) make LEVERAGE,
 * LIQUIDITY and INTEREST_COVERAGE NOT_APPLICABLE: industrial debt thresholds are meaningless for them.
 * Components without inputs are INSUFFICIENT_DATA and excluded from the denominator rather than scored as zero.
 * Below 50% completeness the rating is INSUFFICIENT_DATA and no score is given.
 * A value whose period ended more than 15 months before the company's most recent reported period is stale
 * (typically the company switched XBRL tags) and is ignored rather than mixed with current figures.
 * Valuation ratios are reported for context and never scored.
 */
public class FinancialHealthScorer {

    public static final String VERSION = "health-2026.11-v1";
    private static final long MAX_STALENESS_DAYS = 456;

    private LocalDate reference;
    private List<String> staleNotes;

    private record Value(double v, LocalDate periodEnd, LocalDate filed) {
        static Value of(FinancialFact f) {
            return new Value(f.value(), f.periodEnd(), f.filed());
        }
    }

    public synchronized FinancialHealthResult score(FundamentalsSnapshot f, Double lastPrice) {
        List<HealthMetric> metrics = new ArrayList<>();
        List<HealthComponent> components = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        reference = f.facts().stream().map(FinancialFact::periodEnd).max(LocalDate::compareTo).orElse(null);
        staleNotes = notes;

        Optional<Value> equity = instant(f, Metric.STOCKHOLDERS_EQUITY);
        Optional<Value> debt = instant(f, Metric.LONG_TERM_DEBT);
        Optional<Value> assets = instant(f, Metric.TOTAL_ASSETS);
        Optional<Value> currentAssets = instant(f, Metric.CURRENT_ASSETS);
        Optional<Value> currentLiabilities = instant(f, Metric.CURRENT_LIABILITIES);
        Optional<Value> cash = instant(f, Metric.CASH);
        boolean classified = currentAssets.isPresent() || currentLiabilities.isPresent();
        BalanceSheetType type = classified ? BalanceSheetType.CLASSIFIED : BalanceSheetType.UNCLASSIFIED;

        if (debt.isPresent() && assets.isPresent() && assets.get().v() > 0) {
            metrics.add(ratio("debtToAssets", debt.get().v() / assets.get().v(), debt.get(), assets.get()));
        }
        if (debt.isPresent() && cash.isPresent()) {
            metrics.add(ratio("netDebt", debt.get().v() - cash.get().v(), "USD", debt.get(), cash.get()));
        }
        cash.ifPresent(c -> metrics.add(new HealthMetric("cash", c.v(), "USD", c.periodEnd(), c.filed())));

        components.add(leverage(classified, equity, debt, metrics));
        components.add(liquidity(classified, currentAssets, currentLiabilities, metrics));

        Optional<FinancialFact> revenue = latestAnnual(f, Metric.REVENUE);
        Optional<Value> opIncome = revenue.flatMap(r -> annualAt(f, Metric.OPERATING_INCOME, r.periodEnd()));
        Optional<Value> netIncomeAtRev = revenue.flatMap(r -> annualAt(f, Metric.NET_INCOME, r.periodEnd()));
        revenue.flatMap(r -> annualAt(f, Metric.GROSS_PROFIT, r.periodEnd())).filter(g -> revenue.get().value() > 0)
                .ifPresent(g -> metrics.add(ratio("grossMargin", g.v() / revenue.get().value(), g,
                        Value.of(revenue.get()))));
        netIncomeAtRev.filter(n -> revenue.get().value() > 0).ifPresent(n -> metrics.add(
                ratio("netMargin", n.v() / revenue.get().value(), n, Value.of(revenue.get()))));
        components.add(profitability(revenue, opIncome, metrics));

        Optional<Value> netIncome = latestAnnual(f, Metric.NET_INCOME).map(Value::of);
        components.add(returnOnEquity(f, netIncome, metrics));
        components.add(cashFlow(f, netIncome, metrics, notes));
        components.add(interestCoverage(classified, f, metrics));

        double applicable = 0, available = 0, earned = 0;
        for (HealthComponent c : components) {
            if (c.status() == ComponentStatus.NOT_APPLICABLE) {
                continue;
            }
            applicable += c.maxPoints();
            if (c.status() != ComponentStatus.INSUFFICIENT_DATA) {
                available += c.maxPoints();
                earned += c.points();
            }
        }
        double completeness = applicable == 0 ? 0 : round1(100 * available / applicable);
        Double score = null;
        Rating rating = Rating.INSUFFICIENT_DATA;
        if (completeness >= 50 && available > 0) {
            score = round1(100 * earned / available);
            rating = score >= 70 ? Rating.STRONG : score >= 45 ? Rating.ADEQUATE : Rating.WEAK;
        }
        if (type == BalanceSheetType.UNCLASSIFIED) {
            notes.add("Unclassified balance sheet (typical of financial institutions): leverage, liquidity and "
                    + "interest coverage are not applicable");
        }
        return new FinancialHealthResult(score, rating, completeness, type, components, metrics,
                valuation(f, lastPrice, equity), notes, VERSION);
    }

    private HealthComponent leverage(boolean classified, Optional<Value> equity, Optional<Value> debt,
                                     List<HealthMetric> metrics) {
        String key = "LEVERAGE", name = "Leverage (debt-to-equity)";
        if (!classified) {
            return na(key, name, 25);
        }
        if (equity.isPresent() && equity.get().v() <= 0) {
            return component(key, name, 0, 25, List.of(format("Negative stockholders' equity (%.0f, period %s)",
                    equity.get().v(), equity.get().periodEnd())));
        }
        if (equity.isEmpty() || debt.isEmpty()) {
            return missing(key, name, 25, "Long-term debt or stockholders' equity not reported");
        }
        double de = debt.get().v() / equity.get().v();
        metrics.add(ratio("debtToEquity", de, debt.get(), equity.get()));
        double pts = de <= 0.5 ? 25 : de <= 1 ? 18 : de <= 2 ? 10 : 3;
        return component(key, name, pts, 25, List.of(format("Debt-to-equity %.2f (period %s)", de,
                latest(debt.get(), equity.get()).periodEnd())));
    }

    private HealthComponent liquidity(boolean classified, Optional<Value> ca, Optional<Value> cl,
                                      List<HealthMetric> metrics) {
        String key = "LIQUIDITY", name = "Liquidity (current ratio)";
        if (!classified) {
            return na(key, name, 20);
        }
        if (ca.isEmpty() || cl.isEmpty() || cl.get().v() <= 0) {
            return missing(key, name, 20, "Current assets or current liabilities not reported");
        }
        double cr = ca.get().v() / cl.get().v();
        metrics.add(ratio("currentRatio", cr, ca.get(), cl.get()));
        double pts = cr >= 2 ? 20 : cr >= 1.5 ? 16 : cr >= 1 ? 10 : 3;
        return component(key, name, pts, 20, List.of(format("Current ratio %.2f", cr)));
    }

    private HealthComponent profitability(Optional<FinancialFact> revenue, Optional<Value> opIncome,
                                          List<HealthMetric> metrics) {
        String key = "PROFITABILITY", name = "Operating margin";
        if (revenue.isEmpty() || opIncome.isEmpty() || revenue.get().value() <= 0) {
            return missing(key, name, 15, "Annual revenue or operating income not reported");
        }
        double m = opIncome.get().v() / revenue.get().value();
        metrics.add(ratio("operatingMargin", m, opIncome.get(), Value.of(revenue.get())));
        double pts = m >= 0.20 ? 15 : m >= 0.10 ? 10 : m >= 0 ? 5 : 0;
        return component(key, name, pts, 15, List.of(format("Operating margin %.1f%% (FY ending %s)", m * 100,
                revenue.get().periodEnd())));
    }

    private HealthComponent returnOnEquity(FundamentalsSnapshot f, Optional<Value> netIncome,
                                           List<HealthMetric> metrics) {
        String key = "RETURN_ON_EQUITY", name = "Return on equity";
        Optional<Value> equity = netIncome.flatMap(n ->
                f.instantAtOrBefore(Metric.STOCKHOLDERS_EQUITY, n.periodEnd()).map(Value::of));
        if (netIncome.isEmpty() || equity.isEmpty()) {
            return missing(key, name, 10, "Annual net income or period-end equity not reported");
        }
        if (equity.get().v() <= 0) {
            return component(key, name, 0, 10, List.of("ROE not meaningful: non-positive equity"));
        }
        double roe = netIncome.get().v() / equity.get().v();
        metrics.add(ratio("returnOnEquity", roe, netIncome.get(), equity.get()));
        double pts = roe >= 0.15 ? 10 : roe >= 0.08 ? 6 : roe > 0 ? 3 : 0;
        return component(key, name, pts, 10, List.of(format("ROE %.1f%%", roe * 100)));
    }

    private HealthComponent cashFlow(FundamentalsSnapshot f, Optional<Value> netIncome, List<HealthMetric> metrics,
                                     List<String> notes) {
        String key = "CASH_FLOW", name = "Free cash flow";
        List<FinancialFact> ocfs = f.annual(Metric.OPERATING_CASH_FLOW);
        Optional<FinancialFact> latestOcf = latestAnnual(f, Metric.OPERATING_CASH_FLOW);
        Optional<Value> capex = latestOcf.flatMap(o -> annualAt(f, Metric.CAPEX, o.periodEnd()));
        Optional<Value> samePeriodIncome = latestOcf.flatMap(o -> annualAt(f, Metric.NET_INCOME, o.periodEnd()));
        if (latestOcf.isEmpty() || capex.isEmpty() || samePeriodIncome.isEmpty()) {
            return missing(key, name, 20, "Operating cash flow, capital expenditure or net income not reported "
                    + "for the same latest fiscal year");
        }
        FinancialFact o = latestOcf.get();
        Value ocf = Value.of(o);
        Optional<Value> fcf = Optional.of(new Value(o.value() - capex.get().v(), o.periodEnd(),
                latest(ocf, capex.get()).filed()));
        Optional<Value> prior = priorFcf(f, ocfs, ocfs.indexOf(o));
        if (prior.isPresent()) {
            double cur = fcf.get().v();
            notes.add(format("Free cash flow %s from %.0f to %.0f (FY ending %s)",
                    cur > prior.get().v() ? "improved" : cur < prior.get().v() ? "declined" : "unchanged",
                    prior.get().v(), cur, o.periodEnd()));
        }
        netIncome = samePeriodIncome;
        metrics.add(new HealthMetric("operatingCashFlow", ocf.v(), "USD", ocf.periodEnd(), ocf.filed()));
        metrics.add(new HealthMetric("freeCashFlow", fcf.get().v(), "USD", fcf.get().periodEnd(), fcf.get().filed()));
        List<String> evidence = new ArrayList<>();
        double pts = 0;
        if (fcf.get().v() > 0) {
            pts += 10;
            evidence.add(format("Positive free cash flow %.0f", fcf.get().v()));
        } else {
            evidence.add(format("Negative free cash flow %.0f", fcf.get().v()));
        }
        double ni = netIncome.get().v();
        if (ni > 0) {
            double conv = fcf.get().v() / ni;
            metrics.add(ratio("cashConversion", conv, fcf.get(), netIncome.get()));
            pts += conv >= 0.8 ? 10 : conv >= 0.5 ? 5 : 0;
            evidence.add(format("FCF / net income %.2f", conv));
        } else if (fcf.get().v() > 0) {
            pts += 5;
            evidence.add("Net loss but positive free cash flow");
        }
        return component(key, name, pts, 20, evidence);
    }

    private Optional<Value> priorFcf(FundamentalsSnapshot f, List<FinancialFact> ocfs, int index) {
        if (index == 0) {
            return Optional.empty();
        }
        FinancialFact o = ocfs.get(index - 1);
        return annualAt(f, Metric.CAPEX, o.periodEnd()).map(c -> new Value(o.value() - c.v(), o.periodEnd(), o.filed()));
    }

    private HealthComponent interestCoverage(boolean classified, FundamentalsSnapshot f, List<HealthMetric> metrics) {
        String key = "INTEREST_COVERAGE", name = "Interest coverage";
        if (!classified) {
            return na(key, name, 10);
        }
        Optional<FinancialFact> interest = latestAnnual(f, Metric.INTEREST_EXPENSE);
        Optional<Value> op = interest.flatMap(i -> annualAt(f, Metric.OPERATING_INCOME, i.periodEnd()));
        if (interest.isEmpty() || op.isEmpty() || interest.get().value() <= 0) {
            return missing(key, name, 10, "Interest expense not reported (company may carry little or no debt)");
        }
        double cov = op.get().v() / interest.get().value();
        metrics.add(ratio("interestCoverage", cov, op.get(), Value.of(interest.get())));
        double pts = cov >= 8 ? 10 : cov >= 3 ? 6 : cov >= 1.5 ? 3 : 0;
        return component(key, name, pts, 10, List.of(format("Operating income covers interest %.1fx", cov)));
    }

    private Valuation valuation(FundamentalsSnapshot f, Double price, Optional<Value> equity) {
        List<String> unavailable = new ArrayList<>(List.of(
                "Forward P/E (no licensed earnings-estimates provider)",
                "EV/EBITDA (depreciation and amortization not ingested)",
                "Peer-relative valuation (no industry classification source)"));
        Optional<Value> shares = instant(f, Metric.SHARES_OUTSTANDING);
        if (price == null || price <= 0) {
            unavailable.add("Price-based ratios (no current price)");
            return new Valuation(null, null, null, null, unavailable);
        }
        Double pe = null;
        Optional<FinancialFact> eps = latestAnnual(f, Metric.EPS_DILUTED);
        if (eps.isPresent() && eps.get().value() > 0) {
            pe = price / eps.get().value();
        } else {
            unavailable.add(eps.isPresent() ? "P/E not meaningful (non-positive annual EPS)" : "P/E (no annual EPS)");
        }
        if (shares.isEmpty() || shares.get().v() <= 0) {
            unavailable.add("Market cap, P/S and P/B (shares outstanding not reported)");
            return new Valuation(null, pe, null, null, unavailable);
        }
        double cap = price * shares.get().v();
        Double ps = latestAnnual(f, Metric.REVENUE).filter(r -> r.value() > 0).map(r -> cap / r.value()).orElse(null);
        Double pb = equity.filter(e -> e.v() > 0).map(e -> cap / e.v()).orElse(null);
        if (pb == null) {
            unavailable.add("P/B not meaningful (non-positive or missing equity)");
        }
        return new Valuation(cap, pe, ps, pb, unavailable);
    }

    private Optional<Value> instant(FundamentalsSnapshot f, Metric m) {
        return f.latestInstant(m).filter(this::fresh).map(Value::of);
    }

    private Optional<FinancialFact> latestAnnual(FundamentalsSnapshot f, Metric m) {
        List<FinancialFact> l = f.annual(m);
        return l.isEmpty() ? Optional.empty() : Optional.of(l.get(l.size() - 1)).filter(this::fresh);
    }

    private boolean fresh(FinancialFact x) {
        if (reference == null || !x.periodEnd().isBefore(reference.minusDays(MAX_STALENESS_DAYS))) {
            return true;
        }
        String note = format("%s: latest reported value (period ending %s) is stale and was ignored",
                x.metric(), x.periodEnd());
        if (!staleNotes.contains(note)) {
            staleNotes.add(note);
        }
        return false;
    }

    private static Optional<Value> annualAt(FundamentalsSnapshot f, Metric m, LocalDate periodEnd) {
        return f.annual(m).stream().filter(x -> x.periodEnd().equals(periodEnd)).findFirst().map(Value::of);
    }

    private static Value latest(Value a, Value b) {
        return a.filed().isAfter(b.filed()) ? a : b;
    }

    private static HealthMetric ratio(String key, double v, Value a, Value b) {
        return ratio(key, v, "ratio", a, b);
    }

    private static HealthMetric ratio(String key, double v, String unit, Value a, Value b) {
        Value l = latest(a, b);
        LocalDate end = a.periodEnd().isAfter(b.periodEnd()) ? a.periodEnd() : b.periodEnd();
        return new HealthMetric(key, v, unit, end, l.filed());
    }

    private static HealthComponent component(String key, String name, double pts, double max, List<String> evidence) {
        double share = pts / max;
        ComponentStatus s = share >= 0.7 ? ComponentStatus.PASS : share >= 0.4 ? ComponentStatus.PARTIAL
                : ComponentStatus.FAIL;
        return new HealthComponent(key, name, pts, max, s, List.copyOf(evidence));
    }

    private static HealthComponent na(String key, String name, double max) {
        return new HealthComponent(key, name, 0, max, ComponentStatus.NOT_APPLICABLE,
                List.of("Not applicable to an unclassified (financial-institution style) balance sheet"));
    }

    private static HealthComponent missing(String key, String name, double max, String why) {
        return new HealthComponent(key, name, 0, max, ComponentStatus.INSUFFICIENT_DATA, List.of(why));
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
