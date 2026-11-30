package com.lhakpa.stock_analyzer11102026.watchlist;

import java.time.Instant;
import java.time.LocalDate;

/** One watchlist alert. {@code type} is BREAKOUT, STOP_HIT or STATE_CHANGE; {@code readAt} null = unread. */
public record WatchlistAlert(
        long id,
        String symbol,
        String type,
        LocalDate tradingDate,
        String message,
        Instant createdAt,
        Instant readAt) {
}
