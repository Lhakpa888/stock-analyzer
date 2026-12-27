package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.analysis.opportunity.OpportunityClassifier;
import com.lhakpa.stock_analyzer11102026.analysis.opportunity.OpportunityState;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.Classification;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalAnalyzer;
import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunRepository;
import com.lhakpa.stock_analyzer11102026.provider.FundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.InstitutionalDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.MarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoFundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoMarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.sec.SecCompanyFactsParser;
import com.lhakpa.stock_analyzer11102026.provider.sec.SecEdgarFundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Task 14: reproduces each way a stock with full price history ends up "Insufficient data" in LIVE mode, where
 * five CAN SLIM inputs have no source (earnings surprise, news catalyst, float, industry peers, 13F holdings).
 */
class InsufficientDataCauseTest {

    static final Clock CLOCK = AnalysisServiceTest.CLOCK;
    final ScoringProperties props = new ScoringProperties();

    /** Live mode's placeholder: no 13F source is configured. */
    static final InstitutionalDataProvider NO_13F = new InstitutionalDataProvider() {
        @Override
        public Optional<HoldingsSummary> holdings(String ticker) {
            return Optional.empty();
        }

        @Override
        public String name() {
            return "SEC 13F (not yet implemented)";
        }

        @Override
        public boolean configured() {
            return false;
        }
    };

    AnalysisReport analyze(MarketDataProvider m, FundamentalsProvider f) {
        return new AnalysisService(new ProviderGateway(m, f, NO_13F), props, mock(AnalysisRunRepository.class), CLOCK,
                "LIVE", List.of("SPY", "QQQ")).analyze("AAPL", Timeframe.DAILY);
    }

    AnalysisReport analyze(FundamentalsProvider f) {
        return analyze(new DemoMarketDataProvider(CLOCK), f);
    }

    static FundamentalsProvider fundamentals(Function<String, FundamentalsSnapshot> f) {
        return new FundamentalsProvider() {
            @Override
            public FundamentalsSnapshot fundamentals(String ticker) {
                return f.apply(ticker);
            }

            @Override
            public String name() {
                return "test";
            }
        };
    }

    static FundamentalsProvider failing(RuntimeException e) {
        return fundamentals(t -> {
            throw e;
        });
    }

    static int available(AnalysisReport r) {
        return r.canSlim().components().stream().mapToInt(ComponentScore::metricsAvailable).sum();
    }

    static int expected(AnalysisReport r) {
        return r.canSlim().components().stream().mapToInt(ComponentScore::metricsExpected).sum();
    }

    static List<String> canSlimOnly(List<String> metrics) {
        return metrics.stream().filter(m -> !m.startsWith("Institutional Conviction")).toList();
    }

    OpportunityState state(AnalysisReport r) {
        return new OpportunityClassifier(props).classify(r).map(a -> a.state()).orElse(null);
    }

    @Test
    void workingSecDataGives13Of18InputsWhichClearsTheReadyThreshold() {
        AnalysisReport r = analyze(new DemoFundamentalsProvider(CLOCK));

        assertThat(available(r)).isEqualTo(13);
        assertThat(expected(r)).isEqualTo(18);
        assertThat(r.canSlim().completenessPct()).isEqualTo(72.22)
                .isGreaterThanOrEqualTo(props.getStrongCompletenessPct());
        assertThat(r.dataGap()).isNull();
        assertThat(state(r)).isNotEqualTo(OpportunityState.INSUFFICIENT_DATA);
    }

    @Test
    void oneMoreMissingInputLeavesTooLittleDataForReadyForReview() {
        DemoFundamentalsProvider demo = new DemoFundamentalsProvider(CLOCK);
        AnalysisReport r = analyze(fundamentals(t -> {
            FundamentalsSnapshot s = demo.fundamentals(t);
            return new FundamentalsSnapshot(s.ticker(), s.companyName(),
                    s.facts().stream().filter(x -> x.metric() != Metric.REVENUE).toList(), s.source());
        }));

        assertThat(available(r)).isEqualTo(12);
        assertThat(expected(r)).isEqualTo(18);
        assertThat(r.canSlim().completenessPct()).isEqualTo(66.67)
                .isLessThan(props.getStrongCompletenessPct())
                .isGreaterThanOrEqualTo(props.getMinCompletenessPct());
        assertThat(r.dataGap()).isNull();
        assertThat(state(r)).isNotIn(OpportunityState.READY_FOR_REVIEW, OpportunityState.INSUFFICIENT_DATA);
    }

    @Test
    void anSecFailureAloneMakesAStockWithFullPriceHistoryInsufficientData() {
        AnalysisReport r = analyze(failing(new ProviderUnavailableException("SEC EDGAR unavailable after 3 attempt(s)")));

        assertThat(available(r)).isEqualTo(9);
        assertThat(expected(r)).isEqualTo(19);
        assertThat(r.canSlim().completenessPct()).isEqualTo(47.37).isLessThan(props.getMinCompletenessPct());
        assertThat(r.technical().barCount()).isGreaterThan(300);
        assertThat(state(r)).isEqualTo(OpportunityState.INSUFFICIENT_DATA);
        assertThat(r.classification().classification()).isEqualTo(Classification.INSUFFICIENT_DATA);
        assertThat(r.dataGap().cause()).isEqualTo("SEC earnings data failed: SEC EDGAR unavailable after 3 attempt(s)");
        assertThat(r.dataGap().message()).isEqualTo("Insufficient data: SEC earnings data failed: "
                + "SEC EDGAR unavailable after 3 attempt(s). 47% of CAN SLIM inputs were available; 50% is needed.");
    }

    @Test
    void aMissingSecUserAgentIsNamedAsTheReason() {
        SecEdgarFundamentalsProvider sec = new SecEdgarFundamentalsProvider(RestClient.create(), "https://sec.test/t",
                "https://sec.test/f", "  ",
                new ResilientExecutor("SEC EDGAR", 1, Duration.ZERO, Duration.ZERO, ms -> { }, System::nanoTime),
                new SecCompanyFactsParser(), CLOCK);

        AnalysisReport r = analyze(sec);

        assertThat(r.dataGap().cause()).isEqualTo("SEC earnings data failed because SEC_USER_AGENT is not set");
        assertThat(r.dataGap().message()).startsWith(
                "Insufficient data: SEC earnings data failed because SEC_USER_AGENT is not set.");
        assertThat(new OpportunityClassifier(props).classify(r).orElseThrow().reasons().get(0))
                .isEqualTo(r.dataGap().message());
    }

    @Test
    void aTickerTheSecDoesNotKnowIsReportedAsNoFilingsNotAsAnOutage() {
        AnalysisReport r = analyze(failing(new TickerNotFoundException("AAPL", "SEC EDGAR")));

        assertThat(r.dataGap().cause()).isEqualTo(
                "SEC has no earnings filings for AAPL (usual for ETFs, funds and some foreign companies)");
    }

    @Test
    void aShortPriceHistoryIsNamedWithItsBarCount() {
        DemoMarketDataProvider demo = new DemoMarketDataProvider(CLOCK);
        MarketDataProvider recentOnly = new MarketDataProvider() {
            @Override
            public PriceSeries dailyBars(String symbol, LocalDate from, LocalDate to) {
                PriceSeries s = demo.dailyBars(symbol, from, to);
                return "AAPL".equals(symbol)
                        ? new PriceSeries(symbol, s.timeframe(), s.bars().subList(s.size() - 120, s.size()), s.source())
                        : s;
            }

            @Override
            public String name() {
                return demo.name();
            }
        };

        AnalysisReport r = analyze(recentOnly, new DemoFundamentalsProvider(CLOCK));

        assertThat(r.technicalScore().status()).isEqualTo(ComponentScore.Status.INSUFFICIENT_DATA);
        assertThat(state(r)).isEqualTo(OpportunityState.INSUFFICIENT_DATA);
        assertThat(r.dataGap().cause()).isEqualTo("price history is too short for the 200-day average");
        int needed = TechnicalAnalyzer.requiredBars(Timeframe.DAILY);
        assertThat(r.dataGap().message()).isEqualTo("Insufficient data: price history is too short for the 200-day "
                + "average. 120 daily bars are available; " + needed + " are needed.");
    }

    @Test
    void inputsTheAppHasNoSourceForAreListedApartFromInputsThatFailedToday() {
        AnalysisReport ok = analyze(new DemoFundamentalsProvider(CLOCK));

        assertThat(canSlimOnly(ok.noSourceMetrics())).hasSize(5);
        assertThat(ok.noSourceMetrics()).anyMatch(m -> m.startsWith("Current Quarterly Earnings — Earnings surprise"))
                .anyMatch(m -> m.startsWith("New Highs / Catalysts — Verified catalyst"))
                .anyMatch(m -> m.startsWith("Supply and Demand — Float"))
                .anyMatch(m -> m.startsWith("Leader or Laggard — Industry peer comparison"))
                .anyMatch(m -> m.startsWith("Institutional Sponsorship — Tracked-manager 13F"))
                .anyMatch(m -> m.startsWith("Institutional Conviction — ")); // the 13F conviction score
        assertThat(ok.unavailableMetrics()).noneMatch(m -> m.contains("13F") || m.contains("surprise")
                || m.contains("catalyst") || m.contains("Float") || m.contains("peer"));

        AnalysisReport down = analyze(failing(new ProviderUnavailableException("SEC EDGAR unavailable")));
        // With no quarterly EPS the C scorer stops before it lists earnings surprise, so only 4 appear here. This
        // uneven counting (19 inputs on this path, 18 when SEC works) is left as is and raised with the owner.
        assertThat(canSlimOnly(down.noSourceMetrics())).hasSize(4);
        assertThat(down.unavailableMetrics()).anyMatch(m -> m.contains("Latest quarterly EPS"))
                .noneMatch(m -> m.contains("Earnings surprise") || m.contains("13F"));
    }
}
