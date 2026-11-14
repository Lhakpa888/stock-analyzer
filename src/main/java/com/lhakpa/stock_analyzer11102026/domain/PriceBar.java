package com.lhakpa.stock_analyzer11102026.domain;

import java.time.LocalDate;

/** One adjusted OHLCV bar. Prices are split/dividend adjusted when the provider supports it. */
public record PriceBar(LocalDate date, double open, double high, double low, double close, long volume) {

    public boolean isValid() {
        return date != null
                && open > 0 && high > 0 && low > 0 && close > 0
                && volume >= 0
                && high >= low
                && high >= Math.max(open, close) - 1e-9
                && low <= Math.min(open, close) + 1e-9
                && Double.isFinite(open) && Double.isFinite(high) && Double.isFinite(low) && Double.isFinite(close);
    }
}
