package com.lhakpa.stock_analyzer11102026.trading;

import java.math.BigDecimal;
import java.time.Instant;

/** One order the user reviewed, and what became of it. Fills are not stored here; Alpaca has them. */
public record TradeOrder(long id, String clientOrderId, TradingMode mode, Kind kind, String symbol, long shares,
                         BigDecimal price, BigDecimal stopPrice, Status status, String alpacaOrderId, String message,
                         Instant createdAt, Instant updatedAt) {

    /** STOP is a protective stop-loss placed on shares that have none. */
    public enum Kind { BUY, SELL, STOP }

    public enum Status {
        /** Shown to the user; nothing sent. */
        REVIEWED,
        /** Being placed right now. */
        SUBMITTING,
        /** Alpaca has the order. */
        ACCEPTED,
        /** Alpaca refused it; the message is Alpaca's reason. */
        REJECTED,
        /** It never reached Alpaca, or was not needed; the message says why. */
        NOT_SENT,
        /** Sent, but Alpaca has not confirmed whether it exists. */
        UNKNOWN
    }
}
