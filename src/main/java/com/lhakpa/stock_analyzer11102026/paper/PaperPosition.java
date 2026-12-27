package com.lhakpa.stock_analyzer11102026.paper;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Internal paper-trading ledger entry. {@code markPrice}/{@code unrealizedPnl} are filled in for open positions
 * from the latest stored close; {@code realizedPnl} is filled for closed ones. Internal ledger only — nothing is
 * routed to a broker.
 *
 * <p>Prices stay in the terms of the entry day. Stored bars are re-adjusted for splits and dividends, so marks and
 * exits are converted back by {@code stored close on entryDate / entryPrice}. {@code problem} explains, for an open
 * position, why that conversion (and so a mark) is not possible; null otherwise.
 */
public record PaperPosition(long id, String symbol, double shares, LocalDate entryDate, double entryPrice,
                            double stopPrice, String source, String status,
                            LocalDate exitDate, Double exitPrice, String exitReason,
                            Double markPrice, Double unrealizedPnl, Double realizedPnl,
                            Instant createdAt, String problem) {

    PaperPosition withMark(Double mark) {
        return new PaperPosition(id, symbol, shares, entryDate, entryPrice, stopPrice, source, status,
                exitDate, exitPrice, exitReason, mark,
                mark == null ? null : (mark - entryPrice) * shares, realizedPnl, createdAt, null);
    }

    PaperPosition withRealized() {
        Double pnl = exitPrice == null ? null : (exitPrice - entryPrice) * shares;
        return new PaperPosition(id, symbol, shares, entryDate, entryPrice, stopPrice, source, status,
                exitDate, exitPrice, exitReason, markPrice, unrealizedPnl, pnl, createdAt, problem);
    }

    PaperPosition withProblem(String why) {
        return new PaperPosition(id, symbol, shares, entryDate, entryPrice, stopPrice, source, status,
                exitDate, exitPrice, exitReason, null, null, realizedPnl, createdAt, why);
    }
}
