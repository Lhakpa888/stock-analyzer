package com.lhakpa.stock_analyzer11102026.config;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.application.AnalysisService;
import com.lhakpa.stock_analyzer11102026.application.ProviderGateway;
import com.lhakpa.stock_analyzer11102026.application.ScanScheduler;
import com.lhakpa.stock_analyzer11102026.application.ScanService;
import com.lhakpa.stock_analyzer11102026.analysis.backtest.BacktestService;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketBreadthCalculator;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketBreadthService;
import com.lhakpa.stock_analyzer11102026.config.ScanProperties;
import com.lhakpa.stock_analyzer11102026.ingestion.IngestionRunner;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceHistoryIngestionService;
import com.lhakpa.stock_analyzer11102026.paper.PaperPositionStore;
import com.lhakpa.stock_analyzer11102026.paper.PaperTradingService;
import com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunRepository;
import com.lhakpa.stock_analyzer11102026.persistence.ScanCandidateRepository;
import com.lhakpa.stock_analyzer11102026.persistence.ScanRunRepository;
import com.lhakpa.stock_analyzer11102026.provider.FundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.MarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.UniverseProvider;
import com.lhakpa.stock_analyzer11102026.provider.alpaca.AlpacaMarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.alpaca.AlpacaUniverseProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoFundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoInstitutionalDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoMarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoUniverseProvider;
import com.lhakpa.stock_analyzer11102026.provider.sec.SecCompanyFactsParser;
import com.lhakpa.stock_analyzer11102026.provider.sec.SecEdgarFundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;

@Configuration
@EnableCaching
@EnableScheduling
@EnableConfigurationProperties({ScoringProperties.class, DataProperties.class, ScanProperties.class,
        IngestionProperties.class, com.lhakpa.stock_analyzer11102026.trading.TradingProperties.class})
public class AppConfig {

    @Bean
    Clock clock() {
        return Clock.systemDefaultZone();
    }

    /** One Alpaca rate limiter for every Alpaca client: the limit is per account, not per client. */
    @Bean
    ResilientExecutor alpacaExecutor(DataProperties data) {
        DataProperties.Http http = data.getHttp();
        return ResilientExecutor.standard("Alpaca", http.getMaxAttempts(), Duration.ofMillis(http.getBackoffMillis()),
                Duration.ofMillis(http.getAlpacaMinIntervalMillis()));
    }

    /**
     * One SEC rate limiter shared by every SEC client (fundamentals + 13F), so their combined
     * traffic stays under SEC's 10 requests/second fair-access limit.
     */
    @Bean
    ResilientExecutor secExecutor(DataProperties data) {
        DataProperties.Http http = data.getHttp();
        return ResilientExecutor.standard("SEC EDGAR", http.getMaxAttempts(), Duration.ofMillis(http.getBackoffMillis()),
                Duration.ofMillis(http.getSecMinIntervalMillis()));
    }

    @Bean
    ProviderGateway providerGateway(DataProperties data, Clock clock, ResilientExecutor alpacaExecutor,
                                    ResilientExecutor secExecutor,
                                    com.lhakpa.stock_analyzer11102026.thirteenf.SecThirteenFProvider thirteenF) {
        if (data.getMode() == DataProperties.Mode.DEMO) {
            return new ProviderGateway(new DemoMarketDataProvider(clock), new DemoFundamentalsProvider(clock),
                    new DemoInstitutionalDataProvider(clock));
        }
        DataProperties.Http http = data.getHttp();
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofMillis(http.getConnectTimeoutMillis()));
        rf.setReadTimeout(Duration.ofMillis(http.getReadTimeoutMillis()));
        RestClient client = RestClient.builder().requestFactory(rf).build();

        MarketDataProvider market = new AlpacaMarketDataProvider(client, data.getAlpaca().getBaseUrl(),
                data.getAlpaca().getKeyId(), data.getAlpaca().getSecret(), data.getAlpaca().getFeed(),
                alpacaExecutor, clock);
        FundamentalsProvider fundamentals = new SecEdgarFundamentalsProvider(client, data.getSec().getTickersUrl(),
                data.getSec().getCompanyFactsUrl(), data.getSec().getUserAgent(),
                secExecutor, new SecCompanyFactsParser(), clock);
        return new ProviderGateway(market, fundamentals, thirteenF);
    }

    @Bean
    AnalysisService analysisService(ProviderGateway gateway, ScoringProperties scoring, AnalysisRunRepository repo,
                                    Clock clock, DataProperties data) {
        return new AnalysisService(gateway, scoring, repo, clock, data.getMode().name(), data.getBenchmarks());
    }

    @Bean
    UniverseProvider universeProvider(DataProperties data, ScanProperties scan, Clock clock,
                                      ResilientExecutor alpacaExecutor) {
        if (data.getMode() == DataProperties.Mode.DEMO) {
            return new DemoUniverseProvider();
        }
        return alpacaUniverse(data, new AlpacaUniverseProvider.Selection(scan.effectiveMinPrice(),
                scan.effectiveMaxPrice(), scan.getUniverseMax(), 200), alpacaExecutor);
    }

    static AlpacaUniverseProvider alpacaUniverse(DataProperties data, AlpacaUniverseProvider.Selection selection,
                                                 ResilientExecutor alpacaExecutor) {
        DataProperties.Http http = data.getHttp();
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofMillis(http.getConnectTimeoutMillis()));
        rf.setReadTimeout(Duration.ofMillis(http.getReadTimeoutMillis()));
        RestClient client = RestClient.builder().requestFactory(rf).build();
        return new AlpacaUniverseProvider(client,
                data.getAlpaca().getTradingBaseUrl(), data.getAlpaca().getBaseUrl(), data.getAlpaca().getFeed(),
                data.getAlpaca().getKeyId(), data.getAlpaca().getSecret(), selection, alpacaExecutor);
    }

    @Bean
    ScanService scanService(AnalysisService analysis, UniverseProvider universe, ScanProperties scan,
                            ScoringProperties scoring, ScanRunRepository runs, ScanCandidateRepository candidates,
                            Clock clock, DataProperties data, com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog catalog,
                            com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore master,
                            PriceBarStore priceBarStore, JdbcTemplate jdbc) {
        ScanService service = new ScanService(analysis, universe, catalog, master, priceBarStore,
                new com.lhakpa.stock_analyzer11102026.application.PickReportStore(jdbc), scan, scoring, runs,
                candidates, clock, data.getMode().name());
        service.failInterruptedRuns();
        return service;
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore symbolMasterStore(JdbcTemplate jdbc) {
        return new com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore(jdbc);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog universeCatalog(
            com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore store) {
        return new com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog(store);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.universe.UniverseRefreshService universeRefreshService(
            com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore store, Clock clock) {
        return new com.lhakpa.stock_analyzer11102026.universe.UniverseRefreshService(store, clock);
    }

    @Bean
    ScanScheduler scanScheduler(ScanService scanService, ScanProperties scan) {
        return new ScanScheduler(scanService, scan);
    }

    @Bean
    PriceBarStore priceBarStore(JdbcTemplate jdbc) {
        return new PriceBarStore(jdbc);
    }

    /**
     * Scores past Radar picks. It also has default price downloads fetch Radar tickers from the last 90 days, so
     * the scoreboard keeps getting their prices; the scan's universe is unchanged.
     */
    @Bean
    com.lhakpa.stock_analyzer11102026.application.scoreboard.ScoreboardService scoreboardService(JdbcTemplate jdbc,
            PriceBarStore bars, DataProperties data, Clock clock, IngestionRunner ingestionRunner) {
        var service = new com.lhakpa.stock_analyzer11102026.application.scoreboard.ScoreboardService(
                new com.lhakpa.stock_analyzer11102026.application.scoreboard.ScoreboardStore(jdbc), bars,
                data.getBenchmarks().isEmpty() ? "SPY" : data.getBenchmarks().get(0), clock);
        ingestionRunner.alsoDownload(service::recentTickers);
        return service;
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.analysis.candle.CandleAnalysisService candleAnalysisService(
            PriceBarStore store, Clock clock) {
        return new com.lhakpa.stock_analyzer11102026.analysis.candle.CandleAnalysisService(store, clock);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.analysis.etf.EtfAnalysisService etfAnalysisService(
            PriceBarStore store, com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore master,
            Clock clock, DataProperties data) {
        return new com.lhakpa.stock_analyzer11102026.analysis.etf.EtfAnalysisService(store, master, clock,
                data.getBenchmarks().isEmpty() ? "SPY" : data.getBenchmarks().get(0));
    }

    @Bean
    MarketBreadthService marketBreadthService(PriceBarStore store, DataProperties data) {
        return new MarketBreadthService(store, data.getBenchmarks(), new MarketBreadthCalculator());
    }

    @Bean
    BacktestService backtestService(PriceBarStore store, DataProperties data, ScoringProperties scoring) {
        return new BacktestService(store, data.getBenchmarks(), scoring);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumService momentumService(PriceBarStore store,
            JdbcTemplate jdbc, DataProperties data, IngestionProperties ingestion) {
        return new com.lhakpa.stock_analyzer11102026.analysis.momentum.MomentumService(store, jdbc,
                data.getBenchmarks(), ingestion.getLookbackYears());
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.analysis.validation.PatternStudyService patternStudyService(
            PriceBarStore store) {
        return new com.lhakpa.stock_analyzer11102026.analysis.validation.PatternStudyService(store);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.analysis.validation.BiasValidationService biasValidationService(
            PriceBarStore store, ScoringProperties scoring) {
        return new com.lhakpa.stock_analyzer11102026.analysis.validation.BiasValidationService(store,
                new com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer(scoring),
                new com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBiasService());
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer marketRegimeAnalyzer(
            ScoringProperties scoring) {
        return new com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer(scoring);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.analysis.validation.UniverseResolver universeResolver(
            com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog catalog,
            PriceBarStore store) {
        return new com.lhakpa.stock_analyzer11102026.analysis.validation.UniverseResolver(
                catalog, store);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.analysis.validation.ValidationJobStore validationJobStore(
            JdbcTemplate jdbc) {
        return new com.lhakpa.stock_analyzer11102026.analysis.validation.ValidationJobStore(jdbc);
    }

    /** Async broad-universe validation jobs; the optional ingest path exists only in LIVE mode. */
    @Bean
    com.lhakpa.stock_analyzer11102026.analysis.validation.ValidationJobService validationJobService(
            com.lhakpa.stock_analyzer11102026.analysis.validation.ValidationJobStore jobs,
            com.lhakpa.stock_analyzer11102026.analysis.validation.UniverseResolver resolver,
            com.lhakpa.stock_analyzer11102026.analysis.validation.PatternStudyService patterns,
            com.lhakpa.stock_analyzer11102026.analysis.validation.BiasValidationService bias,
            BacktestService backtests, PriceBarStore store,
            com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer regimeAnalyzer,
            DataProperties data, IngestionProperties ingestion, ProviderGateway gateway,
            PlatformTransactionManager txManager, Clock clock,
            @org.springframework.beans.factory.annotation.Value("${app.validation.workers:2}") int workers) {
        PriceHistoryIngestionService ingestor = null;
        if (data.getMode() == DataProperties.Mode.LIVE) {
            ingestor = new PriceHistoryIngestionService(gateway.marketProvider(), store,
                    new TransactionTemplate(txManager), clock, ingestion.getLookbackYears(),
                    ingestion.getOverlapDays(), data.getAlpaca().getFeed());
        }
        var json = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        return new com.lhakpa.stock_analyzer11102026.analysis.validation.ValidationJobService(
                jobs, resolver, patterns, bias, backtests, store, regimeAnalyzer,
                data.getBenchmarks(), ingestor, json, clock, workers);
    }

    @Bean
    PaperPositionStore paperPositionStore(JdbcTemplate jdbc) {
        return new PaperPositionStore(jdbc);
    }

    @Bean
    PaperTradingService paperTradingService(PaperPositionStore positions, PriceBarStore bars,
                                            ScoringProperties scoring) {
        return new PaperTradingService(positions, bars, scoring);
    }

    /** Places orders only when the user clicks: never pass this bean to a scheduler, scan, ingestion run or exit rule. */
    @Bean
    com.lhakpa.stock_analyzer11102026.trading.TradingService tradingService(
            com.lhakpa.stock_analyzer11102026.trading.TradingProperties trading, DataProperties data, JdbcTemplate jdbc,
            Clock clock, @org.springframework.beans.factory.annotation.Value("${server.address:}") String serverAddress) {
        return com.lhakpa.stock_analyzer11102026.trading.TradingService.create(trading, data, serverAddress, jdbc, clock);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.trading.TradingAccessGuard tradingAccessGuard() {
        return new com.lhakpa.stock_analyzer11102026.trading.TradingAccessGuard();
    }

    // ── SEC 13F institutional holdings ────────────────────────────────────────

    @Bean
    com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFStore thirteenFStore(JdbcTemplate jdbc) {
        return new com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFStore(jdbc);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.thirteenf.SecThirteenFProvider secThirteenFProvider(
            com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFStore store) {
        return new com.lhakpa.stock_analyzer11102026.thirteenf.SecThirteenFProvider(store);
    }

    /** Why 13F loading is off, or null when it can run: it needs LIVE mode and an SEC_USER_AGENT. */
    static String thirteenFUnavailableReason(DataProperties data) {
        if (data.getMode() != DataProperties.Mode.LIVE) {
            return "13F loading needs LIVE data mode (DATA_MODE=LIVE); DEMO mode shows no real filings.";
        }
        String ua = data.getSec().getUserAgent();
        if (ua == null || ua.isBlank()) {
            return "SEC_USER_AGENT is not set. SEC requires a contact e-mail in it before filings can be loaded; "
                    + "add it to secret.env and restart the app.";
        }
        return null;
    }

    /** LIVE mode with SEC_USER_AGENT only (null bean otherwise): loads filings from SEC, maps CUSIPs via OpenFIGI. */
    @Bean
    com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFLoader thirteenFLoader(
            DataProperties data, ResilientExecutor secExecutor, Clock clock,
            com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFStore store,
            com.lhakpa.stock_analyzer11102026.thirteenf.SecThirteenFProvider provider,
            @org.springframework.beans.factory.annotation.Value("${app.thirteenf.quarters:8}") int quarters,
            @org.springframework.beans.factory.annotation.Value("${app.thirteenf.openfigi-url:https://api.openfigi.com/v3/mapping}") String figiUrl,
            @org.springframework.beans.factory.annotation.Value("${app.thirteenf.openfigi-api-key:}") String figiKey) {
        if (thirteenFUnavailableReason(data) != null) {
            return null;
        }
        DataProperties.Http http = data.getHttp();
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofMillis(http.getConnectTimeoutMillis()));
        rf.setReadTimeout(Duration.ofMillis(http.getReadTimeoutMillis()));
        RestClient client = RestClient.builder().requestFactory(rf).build();
        var parser = new com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser();
        var source = new com.lhakpa.stock_analyzer11102026.thirteenf.SecEdgarThirteenFSource(client,
                "https://data.sec.gov/submissions", "https://www.sec.gov/Archives/edgar/data",
                data.getSec().getUserAgent(), parser, secExecutor);
        boolean keyed = figiKey != null && !figiKey.isBlank();
        // OpenFIGI: 25 req/min without a key, 250 req/min with one; 429s back off from 6.5s
        var figi = new com.lhakpa.stock_analyzer11102026.thirteenf.OpenFigiCusipMapper(client, figiUrl, figiKey,
                ResilientExecutor.standard("OpenFIGI", 4, Duration.ofMillis(6500),
                        Duration.ofMillis(keyed ? 250 : 2500)));
        return new com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFLoader(store, source, parser, figi, clock,
                quarters, provider::invalidate);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFRunner thirteenFRunner(
            java.util.Optional<com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFLoader> loader, DataProperties data) {
        com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFRunner.Job job = loader
                .<com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFRunner.Job>map(l -> cik -> cik == null
                        ? l.loadAll() : l.load(cik))
                .orElse(null);
        return new com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFRunner(job, Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "13f-loader");
            t.setDaemon(true);
            return t;
        }), job == null ? thirteenFUnavailableReason(data) : null);
    }

    @Bean
    com.lhakpa.stock_analyzer11102026.watchlist.WatchlistService watchlistService(
            JdbcTemplate jdbc, AnalysisService analysis, ScoringProperties scoring, PriceBarStore bars, Clock clock) {
        var observer = com.lhakpa.stock_analyzer11102026.watchlist.WatchlistService.fromAnalysis(analysis,
                new com.lhakpa.stock_analyzer11102026.analysis.opportunity.OpportunityClassifier(scoring), bars);
        return new com.lhakpa.stock_analyzer11102026.watchlist.WatchlistService(
                new com.lhakpa.stock_analyzer11102026.watchlist.WatchlistStore(jdbc), observer, clock);
    }

    /** After each successful price download, the watchlist is checked against the fresh daily bars. */
    @Bean
    IngestionRunner ingestionRunner(DataProperties data, IngestionProperties ingestion, ProviderGateway gateway,
                                    PriceBarStore store, PlatformTransactionManager txManager, Clock clock,
                                    com.lhakpa.stock_analyzer11102026.watchlist.WatchlistService watchlist,
                                    PaperTradingService paper, ResilientExecutor alpacaExecutor) {
        IngestionRunner.Ingestor ingestor = null;
        IngestionRunner.UniverseSource universe = null;
        if (data.getMode() == DataProperties.Mode.LIVE) {
            ingestor = new PriceHistoryIngestionService(gateway.marketProvider(), store,
                    new TransactionTemplate(txManager), clock, ingestion.getLookbackYears(),
                    ingestion.getOverlapDays(), data.getAlpaca().getFeed())::ingestAll;
            if (ingestion.getUniverseSize() > 0) {
                universe = alpacaUniverse(data, new AlpacaUniverseProvider.Selection(null, null,
                        ingestion.getUniverseSize(), 200), alpacaExecutor)::tickers;
            }
        }
        return new IngestionRunner(ingestor, ingestion, data.getBenchmarks(), Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "price-ingestion");
            t.setDaemon(true);
            return t;
        }), universe, afterIngestion(watchlist, paper));
    }

    /** After each price download: the watchlist check, then the paper exit rules; each isolated from the other. */
    static java.util.List<Runnable> afterIngestion(com.lhakpa.stock_analyzer11102026.watchlist.WatchlistService watchlist,
                                         PaperTradingService paper) {
        return java.util.List.of(watchlist::check, paper::refresh);
    }
}
