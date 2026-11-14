package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.Classification;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunEntity;
import com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunRepository;
import com.lhakpa.stock_analyzer11102026.provider.FundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.MarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoFundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoInstitutionalDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoMarketDataProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AnalysisServiceTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-10T21:00:00Z"), ZoneOffset.UTC);

    final AnalysisRunRepository repo = mock(AnalysisRunRepository.class);
    final ScoringProperties props = new ScoringProperties();

    AnalysisService service(MarketDataProvider m, FundamentalsProvider f) {
        return new AnalysisService(new ProviderGateway(m, f, new DemoInstitutionalDataProvider(CLOCK)), props, repo, CLOCK,
                "DEMO", List.of("SPY", "QQQ"));
    }

    AnalysisService demo() {
        return service(new DemoMarketDataProvider(CLOCK), new DemoFundamentalsProvider(CLOCK));
    }

    @Test
    void producesCompleteExplainableReportForDemoTicker() {
        AnalysisReport r = demo().analyze("aapl", Timeframe.DAILY);

        assertThat(r.ticker()).isEqualTo("AAPL");
        assertThat(r.canSlim().components()).extracting(ComponentScore::key)
                .containsExactly("C", "A", "N", "S", "L", "I", "M");
        assertThat(r.canSlim().total()).isBetween(0.0, 100.0);
        assertThat(r.technicalScore().points()).isBetween(0.0, 100.0);
        assertThat(r.institutionalConviction().points()).isBetween(0.0, 100.0);
        assertThat(r.classification().classification()).isNotNull();
        assertThat(r.explanation().summary()).contains("AAPL");
        assertThat(r.explanation().whatInvalidates()).isNotEmpty();
        assertThat(r.unavailableMetrics()).isNotEmpty();
        assertThat(r.synthetic()).isTrue();
        assertThat(r.dataSources()).isNotEmpty().allMatch(s -> s.info().synthetic());
        assertThat(r.calculationVersion()).isNotBlank();
        assertThat(r.disclaimer()).containsIgnoringCase("not investment advice");
    }

    @Test
    void persistsAnAnalysisRunForHistory() {
        AnalysisReport r = demo().analyze("MSFT", Timeframe.DAILY);
        ArgumentCaptor<AnalysisRunEntity> captor = ArgumentCaptor.forClass(AnalysisRunEntity.class);
        verify(repo).save(captor.capture());
        assertThat(captor.getValue().getTicker()).isEqualTo("MSFT");
        assertThat(captor.getValue().getCanSlimScore()).isEqualTo(r.canSlim().total());
        assertThat(captor.getValue().getClassification()).isEqualTo(r.classification().classification().name());
    }

    @Test
    void weeklyTimeframeIsSupported() {
        AnalysisReport r = demo().analyze("GOOG", Timeframe.WEEKLY);
        assertThat(r.timeframe()).isEqualTo(Timeframe.WEEKLY);
        assertThat(r.technical().timeframe()).isEqualTo(Timeframe.WEEKLY);
    }

    @Test
    void unknownTickerIsReportedNotInvented() {
        assertThatThrownBy(() -> demo().analyze("ZZZZ", Timeframe.DAILY)).isInstanceOf(TickerNotFoundException.class);
    }

    @Test
    void invalidTickerIsRejectedBeforeAnyProviderCall() {
        assertThatThrownBy(() -> demo().analyze("../x", Timeframe.DAILY)).isInstanceOf(InvalidTickerException.class);
    }

    @Test
    void fundamentalsOutageDegradesToInsufficientDataInsteadOfFabricating() {
        FundamentalsProvider down = new FundamentalsProvider() {
            @Override
            public FundamentalsSnapshot fundamentals(String ticker) {
                throw new ProviderUnavailableException("SEC EDGAR unavailable after 3 attempt(s)");
            }

            @Override
            public String name() {
                return "down";
            }
        };
        AnalysisReport r = service(new DemoMarketDataProvider(CLOCK), down).analyze("AAPL", Timeframe.DAILY);

        ComponentScore c = r.canSlim().components().get(0);
        assertThat(c.status()).isEqualTo(ComponentScore.Status.INSUFFICIENT_DATA);
        assertThat(c.points()).isZero();
        assertThat(r.dataWarnings()).anyMatch(w -> w.contains("unavailable"));
        assertThat(r.classification().classification()).isNotEqualTo(Classification.STRONG_BUY_CANDIDATE);
    }

    @Test
    void priceProviderOutagePropagates() {
        MarketDataProvider down = new MarketDataProvider() {
            @Override
            public PriceSeries dailyBars(String symbol, LocalDate from, LocalDate to) {
                throw new ProviderUnavailableException("Alpaca unavailable");
            }

            @Override
            public String name() {
                return "down";
            }
        };
        assertThatThrownBy(() -> service(down, new DemoFundamentalsProvider(CLOCK)).analyze("AAPL", Timeframe.DAILY))
                .isInstanceOf(ProviderUnavailableException.class);
    }

    @Test
    void priceChartAlignsMovingAveragesWithBars() {
        var chart = demo().prices("NVDA", Timeframe.DAILY);
        assertThat(chart.bars()).isNotEmpty();
        assertThat(chart.smaLong()).hasSameSizeAs(chart.bars());
        assertThat(chart.smaLong().get(0)).isNull();
        assertThat(chart.smaLong().get(chart.smaLong().size() - 1)).isNotNull();
    }
}
