package com.lhakpa.stock_analyzer11102026.domain;

import java.time.LocalDate;

/**
 * A single reported financial value with point-in-time metadata.
 *
 * @param periodStart null for instant facts (balance-sheet values, shares outstanding)
 * @param filed       SEC filing date; the fact is unknown to the market before this date
 * @param derived     true when computed by this application (e.g. Q4 = FY - Q1..Q3) rather than reported
 */
public record FinancialFact(
        Metric metric,
        PeriodType periodType,
        LocalDate periodStart,
        LocalDate periodEnd,
        Integer fiscalYear,
        String fiscalPeriod,
        double value,
        LocalDate filed,
        String form,
        boolean derived) {

    public enum Metric {
        EPS_DILUTED, REVENUE, NET_INCOME, STOCKHOLDERS_EQUITY, SHARES_OUTSTANDING,
        TOTAL_ASSETS, CURRENT_ASSETS, CURRENT_LIABILITIES, CASH, LONG_TERM_DEBT,
        GROSS_PROFIT, OPERATING_INCOME, INTEREST_EXPENSE, OPERATING_CASH_FLOW, CAPEX
    }

    public enum PeriodType { QUARTER, ANNUAL, INSTANT }
}
