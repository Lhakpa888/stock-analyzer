package com.lhakpa.stock_analyzer11102026.provider;

import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;

public interface FundamentalsProvider {

    /**
     * All known reported facts for a ticker, each with its filing date. Callers apply point-in-time filtering.
     *
     * @throws TickerNotFoundException     if the ticker cannot be mapped to a filer
     * @throws ProviderUnavailableException if the provider fails after retries
     */
    FundamentalsSnapshot fundamentals(String ticker);

    String name();
}
