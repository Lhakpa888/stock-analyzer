package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.analysis.canslim.CanSlimInput;
import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBias;
import com.lhakpa.stock_analyzer11102026.analysis.forecast.DirectionalBiasService;
import com.lhakpa.stock_analyzer11102026.analysis.canslim.CanSlimResult;
import com.lhakpa.stock_analyzer11102026.analysis.canslim.CanSlimScorer;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthResult;
import com.lhakpa.stock_analyzer11102026.analysis.health.FinancialHealthScorer;
import com.lhakpa.stock_analyzer11102026.analysis.institutional.InstitutionalConvictionScorer;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ClassificationInput;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ClassificationResult;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ResearchClassifier;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.Indicators;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSetupScorer;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TradeSetup;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TradeSetupEvaluator;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunEntity;
import com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunRepository;
import com.lhakpa.stock_analyzer11102026.provider.ProviderNotConfiguredException;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import com.lhakpa.stock_analyzer11102026.provider.support.DataQualityValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Orchestrates data retrieval, analysis, classification, explanation and persistence for one ticker. */
public class AnalysisService {

    public static final String CALCULATION_VERSION = "canslim-2026.11-v1";
    public static final String DISCLAIMER = "Research classification only — not investment advice and not a "
            + "recommendation or order to buy or sell. Scores summarize historical data and do not predict future "
            + "returns. Verify all data independently before making decisions.";

    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);

    private final ProviderGateway gateway;
    private final ScoringProperties props;
    private final AnalysisRunRepository repository;
    private final Clock clock;
    private final String dataMode;
    private final List<String> benchmarks;

    private final DataQualityValidator validator;
    private final TechnicalAnalyzer technicalAnalyzer;
    private final MarketRegimeAnalyzer regimeAnalyzer;
    private final CanSlimScorer canSlimScorer;
    private final TechnicalSetupScorer technicalScorer;
    private final InstitutionalConvictionScorer convictionScorer;
    private final TradeSetupEvaluator setupEvaluator;
    private final ResearchClassifier classifier;
    private final ExplanationGenerator explanations;
    private final FinancialHealthScorer healthScorer = new FinancialHealthScorer();
    private final DirectionalBiasService biasService = new DirectionalBiasService();

    public AnalysisService(ProviderGateway gateway, ScoringProperties props, AnalysisRunRepository repository, Clock clock,
                           String dataMode, List<String> benchmarks) {
        this.gateway = gateway;
        this.props = props;
        this.repository = repository;
        this.clock = clock;
        this.dataMode = dataMode;
        this.benchmarks = List.copyOf(benchmarks);
        this.validator = new DataQualityValidator(props);
        this.technicalAnalyzer = new TechnicalAnalyzer(props);
        this.regimeAnalyzer = new MarketRegimeAnalyzer(props);
        this.canSlimScorer = CanSlimScorer.withDefaults(props);
        this.technicalScorer = new TechnicalSetupScorer(props);
        this.convictionScorer = new InstitutionalConvictionScorer(props);
        this.setupEvaluator = new TradeSetupEvaluator(props);
        this.classifier = new ResearchClassifier(props);
        this.explanations = new ExplanationGenerator(props);
    }

    /**
     * A report together with the inputs it was computed from: the validated daily prices, the first benchmark's
     * daily prices (empty when unavailable) and the fundamentals as filed on the analysis date.
     */
    public record Analysis(AnalysisReport report, PriceSeries daily, PriceSeries benchmark,
                           FundamentalsSnapshot fundamentals) {
    }

    public AnalysisReport analyze(String rawTicker, Timeframe timeframe) {
        return analyzeWithInputs(rawTicker, timeframe).report();
    }

    public Analysis analyzeWithInputs(String rawTicker, Timeframe timeframe) {
        String ticker = TickerValidator.normalize(rawTicker);
        LocalDate today = LocalDate.now(clock);
        List<String> warnings = new ArrayList<>();
        List<AnalysisReport.SourceEntry> sources = new ArrayList<>();

        PriceSeries daily = loadPrices(ticker, today, warnings);
        sources.add(new AnalysisReport.SourceEntry("Prices " + ticker, daily.source()));

        List<PriceSeries> benchDaily = new ArrayList<>();
        for (String b : benchmarks) {
            PriceSeries s = loadBenchmark(b, today, warnings);
            benchDaily.add(s);
            if (s.source() != null) {
                sources.add(new AnalysisReport.SourceEntry("Benchmark " + b, s.source()));
            }
        }

        String[] fundamentalsCause = new String[1];
        FundamentalsSnapshot fundamentals = loadFundamentals(ticker, warnings, fundamentalsCause).asOf(today);
        if (fundamentals.source() != null && fundamentals.source().retrievedAt() != null) {
            sources.add(new AnalysisReport.SourceEntry("Fundamentals " + ticker, fundamentals.source()));
        }
        HoldingsSummary holdings = loadHoldings(ticker, warnings);
        if (holdings != null && holdings.source() != null) {
            sources.add(new AnalysisReport.SourceEntry("Institutional holdings " + ticker, holdings.source()));
        }

        PriceSeries stockTf = timeframe == Timeframe.WEEKLY ? daily.toWeekly() : daily;
        TechnicalSnapshot tech = technicalAnalyzer.analyze(stockTf);
        PriceSeries primaryBench = benchDaily.isEmpty() ? null : benchDaily.get(0);
        TechnicalSnapshot benchTech = primaryBench == null || primaryBench.isEmpty() ? null
                : technicalAnalyzer.analyze(timeframe == Timeframe.WEEKLY ? primaryBench.toWeekly() : primaryBench);
        MarketRegimeResult regime = regimeAnalyzer.analyze(benchDaily);

        CanSlimResult canSlim = canSlimScorer.score(new CanSlimInput(fundamentals, tech, benchTech, holdings, regime, today));
        ComponentScore techScore = technicalScorer.score(tech);
        ComponentScore conviction = convictionScorer.score(holdings, today);
        TradeSetup setup = setupEvaluator.evaluate(tech);
        FinancialHealthResult health = healthScorer.score(fundamentals, daily.last().close());
        ClassificationResult cls = classifier.classify(new ClassificationInput(canSlim.total(), techScore.points(),
                regime.regime(), canSlim.components(), setup, canSlim.completenessPct()));

        List<String> strengths = new ArrayList<>();
        List<String> weaknesses = new ArrayList<>();
        Set<String> unavailable = new LinkedHashSet<>();
        Set<String> noSource = new LinkedHashSet<>();
        List<ComponentScore> all = new ArrayList<>(canSlim.components());
        all.add(techScore);
        all.add(conviction);
        for (ComponentScore c : all) {
            switch (c.status()) {
                case PASS -> strengths.add(c.name() + ": " + first(c.evidence(), "criteria met"));
                case FAIL -> weaknesses.add(c.name() + ": " + first(c.warnings(), "criteria not met"));
                case INSUFFICIENT_DATA -> weaknesses.add(c.name() + ": insufficient data");
                default -> { }
            }
            boolean noHoldingsSource = !gateway.institutionalConfigured()
                    && (c.key().equals("I") || c == conviction);
            for (String m : c.missing()) {
                (noHoldingsSource || c.noSource().contains(m) ? noSource : unavailable).add(c.name() + " — " + m);
            }
        }
        regime.missing().forEach(m -> unavailable.add("Market Direction — " + m));
        warnings.addAll(tech.warnings());

        List<String> allMissing = new ArrayList<>(unavailable);
        allMissing.addAll(noSource);
        AnalysisReport.Explanation explanation = explanations.generate(ticker, cls, canSlim, techScore, conviction, tech,
                setup, regime, List.copyOf(allMissing));
        DataGap gap = DataGap.of(canSlim, techScore, tech, timeframe, fundamentalsCause[0], props);
        boolean synthetic = sources.stream().anyMatch(s -> s.info() != null && s.info().synthetic());

        DirectionalBias forecast = biasService.score(stockTf.bars(), tech, regime.regime(), clock);
        AnalysisReport report = new AnalysisReport(ticker, fundamentals.companyName(), timeframe, daily.last().date(),
                clock.instant(), CALCULATION_VERSION, dataMode, synthetic, cls, canSlim, techScore, conviction,
                health, canSlim.completenessPct(), tech, setup, regime, forecast, holdings, strengths, weaknesses,
                List.copyOf(unavailable), warnings, sources, explanation, DISCLAIMER, List.copyOf(noSource), gap);

        repository.save(new AnalysisRunEntity(ticker, timeframe.name(), cls.classification().name(), canSlim.total(),
                techScore.points(), conviction.points(), canSlim.completenessPct(), regime.regime().name(), dataMode,
                CALCULATION_VERSION, report.asOf(), report.generatedAt()));
        log.info("analysis ticker={} timeframe={} classification={} canSlim={} technical={} completeness={} mode={}",
                ticker, timeframe, cls.classification(), canSlim.total(), techScore.points(), canSlim.completenessPct(),
                dataMode);
        return new Analysis(report, daily, primaryBench == null ? new PriceSeries(null, Timeframe.DAILY, List.of(), null)
                : primaryBench, fundamentals);
    }

    public PriceChartResponse prices(String rawTicker, Timeframe timeframe) {
        String ticker = TickerValidator.normalize(rawTicker);
        PriceSeries daily = loadPrices(ticker, LocalDate.now(clock), new ArrayList<>());
        PriceSeries s = timeframe == Timeframe.WEEKLY ? daily.toWeekly() : daily;
        double[] c = s.closes();
        return new PriceChartResponse(ticker, timeframe, s.bars(), timeframe.maShort(), timeframe.maMid(),
                timeframe.maLong(), toList(Indicators.sma(c, timeframe.maShort())),
                toList(Indicators.sma(c, timeframe.maMid())), toList(Indicators.sma(c, timeframe.maLong())), s.source());
    }

    public MarketRegimeResult marketRegime() {
        LocalDate today = LocalDate.now(clock);
        List<PriceSeries> series = benchmarks.stream().map(b -> loadBenchmark(b, today, new ArrayList<>())).toList();
        return regimeAnalyzer.analyze(series);
    }

    public List<AnalysisRunSummary> history(String rawTicker) {
        String ticker = TickerValidator.normalize(rawTicker);
        return repository.findTop50ByTickerOrderByCreatedAtDesc(ticker).stream().map(AnalysisRunSummary::from).toList();
    }

    private PriceSeries loadPrices(String ticker, LocalDate today, List<String> warnings) {
        PriceSeries raw = gateway.dailyBars(ticker, historyStart(today), today);
        DataQualityValidator.Result q = validator.validate(raw, today);
        q.warnings().forEach(w -> warnings.add(ticker + " prices: " + w));
        if (q.series().isEmpty()) {
            throw new InsufficientDataException("No valid price history available for " + ticker);
        }
        return q.series();
    }

    private PriceSeries loadBenchmark(String symbol, LocalDate today, List<String> warnings) {
        try {
            DataQualityValidator.Result q = validator.validate(gateway.dailyBars(symbol, historyStart(today), today), today);
            q.warnings().forEach(w -> warnings.add("Benchmark " + symbol + ": " + w));
            return q.series();
        } catch (ProviderUnavailableException | TickerNotFoundException e) {
            warnings.add("Benchmark " + symbol + " unavailable: " + e.getMessage());
            return new PriceSeries(symbol, Timeframe.DAILY, List.of(), null);
        }
    }

    /** {@code cause[0]} gets why earnings data is missing today, in the words a "Insufficient data" reason uses. */
    private FundamentalsSnapshot loadFundamentals(String ticker, List<String> warnings, String[] cause) {
        try {
            return gateway.fundamentals(ticker);
        } catch (ProviderNotConfiguredException e) {
            warnings.add("Fundamentals unavailable: " + e.getMessage());
            cause[0] = "SEC earnings data failed because " + e.setting() + " is not set";
            return FundamentalsSnapshot.empty(ticker, e.getMessage());
        } catch (ProviderUnavailableException e) {
            warnings.add("Fundamentals unavailable: " + e.getMessage());
            cause[0] = "SEC earnings data failed: " + e.getMessage();
            return FundamentalsSnapshot.empty(ticker, e.getMessage());
        } catch (TickerNotFoundException e) {
            warnings.add("No fundamentals found for " + ticker + " (e.g. ETF or non-SEC filer): " + e.getMessage());
            cause[0] = "SEC has no earnings filings for " + ticker
                    + " (usual for ETFs, funds and some foreign companies)";
            return FundamentalsSnapshot.empty(ticker, e.getMessage());
        }
    }

    private HoldingsSummary loadHoldings(String ticker, List<String> warnings) {
        try {
            HoldingsSummary h = gateway.holdings(ticker).orElse(null);
            if (h == null) {
                warnings.add("No tracked-manager holdings data for " + ticker + " from " + gateway.institutionalProviderName());
            }
            return h;
        } catch (ProviderUnavailableException e) {
            warnings.add("Institutional holdings unavailable: " + e.getMessage());
            return null;
        }
    }

    private static LocalDate historyStart(LocalDate today) {
        return today.minusYears(2).minusDays(30);
    }

    private static String first(List<String> l, String fallback) {
        return l.isEmpty() ? fallback : l.get(0);
    }

    private static List<Double> toList(double[] v) {
        return Arrays.stream(v).mapToObj(d -> Double.isFinite(d) ? Math.round(d * 100.0) / 100.0 : null).toList();
    }

    public ScoringProperties scoringProperties() {
        return props;
    }

    public String dataMode() {
        return dataMode;
    }
}
