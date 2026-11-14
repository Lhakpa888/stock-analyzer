package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.config.ScanProperties;
import com.lhakpa.stock_analyzer11102026.persistence.ScanCandidateEntity;
import com.lhakpa.stock_analyzer11102026.persistence.ScanCandidateRepository;
import com.lhakpa.stock_analyzer11102026.persistence.ScanRunEntity;
import com.lhakpa.stock_analyzer11102026.persistence.ScanRunRepository;
import com.lhakpa.stock_analyzer11102026.provider.UniverseProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoFundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoInstitutionalDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoMarketDataProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ScanServiceTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-10T21:00:00Z"), ZoneOffset.UTC);

    final ScanRunRepository runs = mock(ScanRunRepository.class);
    final ScanCandidateRepository candidates = mock(ScanCandidateRepository.class);
    final AtomicLong ids = new AtomicLong(1);

    @BeforeEach
    void stubRepos() {
        when(runs.save(any(ScanRunEntity.class))).thenAnswer(inv -> {
            ScanRunEntity e = inv.getArgument(0);
            try {
                var f = ScanRunEntity.class.getDeclaredField("id");
                f.setAccessible(true);
                f.set(e, ids.getAndIncrement());
            } catch (Exception ignored) { }
            return e;
        });
        when(candidates.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    ScanService service(UniverseProvider universe, ScanProperties scan) {
        ProviderGateway gateway = new ProviderGateway(new DemoMarketDataProvider(CLOCK),
                new DemoFundamentalsProvider(CLOCK), new DemoInstitutionalDataProvider(CLOCK));
        AnalysisService analysis = new AnalysisService(gateway, new ScoringProperties(),
                mock(com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunRepository.class), CLOCK, "DEMO",
                List.of("SPY", "QQQ"));
        return new ScanService(analysis, universe, scan, new ScoringProperties(), runs, candidates, CLOCK, "DEMO");
    }

    static UniverseProvider universe(List<String> tickers) {
        return new UniverseProvider() {
            @Override
            public List<String> tickers() {
                return tickers;
            }

            @Override
            public String name() {
                return "Test universe";
            }
        };
    }

    static UniverseProvider failingUniverse() {
        return new UniverseProvider() {
            @Override
            public List<String> tickers() {
                throw new com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException("no universe");
            }

            @Override
            public String name() {
                return "Failing universe";
            }
        };
    }

    ScanProperties defaultScan() {
        ScanProperties p = new ScanProperties();
        p.setMinPrice(0.0);
        p.setMaxPrice(1000.0);
        p.setMinAvgDollarVolume50(0);
        return p;
    }

    @Test
    void scanProducesRankedCandidatesAndCompletesRun() {
        UniverseProvider universe = universe(List.of("AAPL", "MSFT", "GOOG", "NVDA", "INTC"));
        ScanProperties p = defaultScan();
        p.setMinCanSlim(0.0);
        ScanRunEntity run = service(universe, p).scan("MANUAL");

        assertThat(run.getStatus()).isEqualTo("COMPLETED");
        assertThat(run.getUniverseSize()).isEqualTo(5);
        assertThat(run.getAnalyzedCount()).isEqualTo(5);
        assertThat(run.getCandidateCount()).isGreaterThan(0);
        assertThat(run.getSkippedCount() + run.getCandidateCount()).isEqualTo(5);

        ArgumentCaptor<List<ScanCandidateEntity>> captor = ArgumentCaptor.forClass(List.class);
        org.mockito.Mockito.verify(candidates).saveAll(captor.capture());
        List<ScanCandidateEntity> saved = captor.getValue();
        assertThat(saved).isSortedAccordingTo((a, b) -> Double.compare(b.getCanSlimScore(), a.getCanSlimScore()));
        assertThat(saved).extracting(ScanCandidateEntity::getRank).containsExactly(
                saved.stream().map(ScanCandidateEntity::getRank).sorted().toArray(Integer[]::new));
        assertThat(saved).allMatch(c -> c.getState() != null && c.getTicker() != null);
    }

    @Test
    void defaultFiltersYieldADemoRadarCandidate() {
        ScanRunEntity run = service(new com.lhakpa.stock_analyzer11102026.provider.demo.DemoUniverseProvider(),
                new ScanProperties()).scan("SCHEDULED");

        assertThat(run.getStatus()).isEqualTo("COMPLETED");
        assertThat(run.getUniverseSize()).isEqualTo(6);
        ArgumentCaptor<List<ScanCandidateEntity>> captor = ArgumentCaptor.forClass(List.class);
        org.mockito.Mockito.verify(candidates).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(ScanCandidateEntity::getTicker).containsExactly("AMD");
        ScanCandidateEntity amd = captor.getValue().get(0);
        assertThat(amd.getState()).isEqualTo("WATCHLIST");
        assertThat(amd.getRank()).isEqualTo(1);
        assertThat(amd.getLastPrice()).isBetween(20.0, 50.0);
        assertThat(amd.getCanSlimScore()).isGreaterThanOrEqualTo(new ScoringProperties().getWatchlistCanSlim());
    }

    @Test
    void priceFilterExcludesOutOfRangeTickers() {
        ScanProperties p = defaultScan();
        p.setMinPrice(20.0);
        p.setMaxPrice(30.0);
        UniverseProvider universe = universe(List.of("AAPL", "MSFT", "GOOG", "NVDA", "INTC"));
        ScanRunEntity run = service(universe, p).scan("MANUAL");
        ArgumentCaptor<List<ScanCandidateEntity>> captor = ArgumentCaptor.forClass(List.class);
        org.mockito.Mockito.verify(candidates).saveAll(captor.capture());
        assertThat(captor.getValue()).allMatch(c -> c.getLastPrice() >= 20 && c.getLastPrice() <= 30);
        assertThat(run.getCandidateCount()).isEqualTo(captor.getValue().size());
    }

    @Test
    void unsetPriceBoundsMeanNoPriceFilter() {
        ScanProperties narrow = defaultScan();
        narrow.setMinPrice(20.0);
        narrow.setMaxPrice(30.0);
        ScanProperties unbounded = defaultScan();
        unbounded.setMinPrice(null);
        unbounded.setMaxPrice(null);
        narrow.setMinCanSlim(0.0);
        unbounded.setMinCanSlim(0.0);
        UniverseProvider universe = universe(List.of("AAPL", "MSFT", "GOOG", "NVDA", "INTC"));

        int narrowCount = service(universe, narrow).scan("MANUAL").getCandidateCount();
        int unboundedCount = service(universe, unbounded).scan("MANUAL").getCandidateCount();

        assertThat(unboundedCount).isGreaterThan(narrowCount);
    }

    @Test
    void universeFailureMarksRunFailed() {
        UniverseProvider down = failingUniverse();
        ScanProperties p = defaultScan();
        try {
            service(down, p).scan("SCHEDULED");
        } catch (RuntimeException expected) { }
        ArgumentCaptor<ScanRunEntity> captor = ArgumentCaptor.forClass(ScanRunEntity.class);
        org.mockito.Mockito.verify(runs, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        assertThat(captor.getAllValues()).anyMatch(e -> "FAILED".equals(e.getStatus()));
    }

    @Test
    void latestRadarEmptyWhenNoRuns() {
        when(runs.findTopByOrderByStartedAtDesc()).thenReturn(java.util.Optional.empty());
        assertThat(service(universe(List.of("AAPL")), defaultScan()).latestRadar()).isEmpty();
    }
}
