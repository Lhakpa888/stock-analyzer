package com.lhakpa.stock_analyzer11102026.provider;

import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;

import java.time.LocalDate;

public interface MarketDataProvider {

    /**
     * Daily split/dividend-adjusted OHLCV bars, oldest first.
     *
     * @throws TickerNotFoundException     if the symbol is unknown to the provider
     * @throws ProviderUnavailableException if the provider fails after retries
     */
    PriceSeries dailyBars(String symbol, LocalDate from, LocalDate to);

    String name();
}
