package com.lhakpa.stock_analyzer11102026.analysis.validation;

import java.time.LocalDate;

/**
 * Shared chronological development / out-of-sample split for validation studies.
 *
 * <ul>
 *   <li>One calendar cutoff applies to every symbol, so OOS observations never share dates
 *       (and therefore market moves) with another symbol's development observations.</li>
 *   <li>Development observations whose forward window reaches the cutoff are purged for
 *       that horizon — their outcome would otherwise be measured on OOS-period prices.</li>
 * </ul>
 */
public final class DevOosSplit {

    /** Fraction of the effective data span assigned to development. */
    public static final double DEV_FRACTION = 0.7;
    /** Extra calendar days on top of the weekday conversion — covers market holidays. */
    private static final int HOLIDAY_BUFFER_DAYS = 5;

    private DevOosSplit() { }

    /**
     * Default cutoff at {@value #DEV_FRACTION} of the effective span: the requested range
     * clamped to the stored data span. Null when the span is unknown or empty.
     */
    public static LocalDate defaultCutoff(LocalDate from, LocalDate to, UniverseResolver.Coverage coverage) {
        if (coverage == null || coverage.dataFrom() == null || coverage.dataTo() == null) {
            return null;
        }
        LocalDate start = from != null && from.isAfter(coverage.dataFrom()) ? from : coverage.dataFrom();
        LocalDate end = to != null && to.isBefore(coverage.dataTo()) ? to : coverage.dataTo();
        if (!start.isBefore(end)) {
            return null;
        }
        long days = end.toEpochDay() - start.toEpochDay();
        return start.plusDays((long) (days * DEV_FRACTION));
    }

    /**
     * Conservative calendar-day length of an {@code horizon}-session forward window
     * (5 sessions ≈ 7 calendar days, plus a holiday buffer). Used where only event dates —
     * not bar indices — are available; it purges slightly more than strictly necessary.
     */
    public static int calendarSpan(int horizon) {
        return (int) Math.ceil(horizon * 7 / 5.0) + HOLIDAY_BUFFER_DAYS;
    }

    /** True when a development observation's {@code horizon} window may end on/after the cutoff. */
    public static boolean crossesCutoff(LocalDate date, int horizon, LocalDate cutoff) {
        return cutoff != null && date.isBefore(cutoff)
                && !date.plusDays(calendarSpan(horizon)).isBefore(cutoff);
    }
}
