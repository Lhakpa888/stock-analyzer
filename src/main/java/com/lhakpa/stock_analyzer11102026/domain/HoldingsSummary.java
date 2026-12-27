package com.lhakpa.stock_analyzer11102026.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * Aggregated 13F-style holdings of tracked managers for one stock.
 * Share changes are differences between reported quarter-end holdings, not executed trades.
 *
 * @param periodOfReport    quarter-end date the holdings describe
 * @param latestFilingDate  most recent filing date among included filings (data is not known before this date)
 */
public record HoldingsSummary(
        String ticker,
        LocalDate periodOfReport,
        LocalDate latestFilingDate,
        List<Position> positions,
        DataSourceInfo source) {

    public enum Change { NEW, INCREASED, REDUCED, UNCHANGED, SOLD_OUT }

    public record Position(String managerName, String managerCik, long sharesReported, Double sharesChangePct,
                           Double portfolioWeightPct, Change change, LocalDate filingDate) {
    }

    public HoldingsSummary {
        positions = List.copyOf(positions);
    }

    /**
     * Positions whose filing was public on or before {@code asOf}; null when none are visible.
     * A summary with no positions means "data loaded, no tracked manager holds it" and stays
     * visible once its latest filing is public — that is an answer, not missing data.
     */
    public HoldingsSummary visibleAsOf(LocalDate asOf) {
        if (positions.isEmpty()) {
            return latestFilingDate != null && !latestFilingDate.isAfter(asOf) ? this : null;
        }
        List<Position> visible = positions.stream()
                .filter(p -> p.filingDate() != null && !p.filingDate().isAfter(asOf)).toList();
        if (visible.isEmpty()) {
            return null;
        }
        LocalDate latest = visible.stream().map(Position::filingDate).max(LocalDate::compareTo).orElseThrow();
        return new HoldingsSummary(ticker, periodOfReport, latest, visible, source);
    }

    /** Managers still holding at period end (excludes sold-out positions). */
    public long currentHolders() {
        return positions.stream().filter(p -> p.change() != Change.SOLD_OUT).count();
    }

    public long count(Change change) {
        return positions.stream().filter(p -> p.change() == change).count();
    }

    public Double averageWeightPct() {
        return positions.stream().filter(p -> p.change() != Change.SOLD_OUT && p.portfolioWeightPct() != null)
                .mapToDouble(Position::portfolioWeightPct).average().stream().boxed().findFirst().orElse(null);
    }
}
