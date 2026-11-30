package com.lhakpa.stock_analyzer11102026.watchlist;

import java.time.Instant;
import java.time.LocalDate;

/**
 * A followed symbol plus what the last end-of-day check saw. {@code stopLevel} is fixed when the
 * symbol is added; {@code stopHitOn} records the day the stop was first touched (alerted once).
 */
public record WatchlistItem(
        long id,
        String symbol,
        Double stopLevel,
        String lastState,
        boolean lastBreakout,
        LocalDate lastCheckedDate,
        Double lastClose,
        Double lastEntry,
        LocalDate stopHitOn,
        String lastError,
        Instant addedAt,
        Instant checkedAt) {
}
