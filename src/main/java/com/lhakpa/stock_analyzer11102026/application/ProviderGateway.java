package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.provider.FundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.InstitutionalDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.MarketDataProvider;
import org.springframework.cache.annotation.Cacheable;

import java.time.LocalDate;
import java.util.Optional;

/** Single entry point to the configured providers; successful responses are cached (failures are never cached). */
public class ProviderGateway {

    private final MarketDataProvider market;
    private final FundamentalsProvider fundamentals;
    private final InstitutionalDataProvider institutional;

    public ProviderGateway(MarketDataProvider market, FundamentalsProvider fundamentals,
                           InstitutionalDataProvider institutional) {
        this.market = market;
        this.fundamentals = fundamentals;
        this.institutional = institutional;
    }

    @Cacheable(cacheNames = "bars", key = "#symbol + ':' + #from + ':' + #to")
    public PriceSeries dailyBars(String symbol, LocalDate from, LocalDate to) {
        return market.dailyBars(symbol, from, to);
    }

    @Cacheable(cacheNames = "fundamentals", key = "#ticker")
    public FundamentalsSnapshot fundamentals(String ticker) {
        return fundamentals.fundamentals(ticker);
    }

    @Cacheable(cacheNames = "holdings", key = "#ticker")
    public Optional<HoldingsSummary> holdings(String ticker) {
        return institutional.holdings(ticker);
    }

    /** Uncached provider, for ingestion jobs that must always see the provider's current data. */
    public MarketDataProvider marketProvider() {
        return market;
    }

    public String marketProviderName() {
        return market.name();
    }

    public String fundamentalsProviderName() {
        return fundamentals.name();
    }

    public String institutionalProviderName() {
        return institutional.name();
    }

    public boolean institutionalConfigured() {
        return institutional.configured();
    }

    public java.util.Optional<com.lhakpa.stock_analyzer11102026.provider.SourceHealth.Snapshot> fundamentalsHealth() {
        return fundamentals.health();
    }
}
