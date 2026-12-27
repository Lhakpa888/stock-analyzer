package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.config.ScanProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.persistence.ScanCandidateEntity;
import com.lhakpa.stock_analyzer11102026.persistence.ScanCandidateRepository;
import com.lhakpa.stock_analyzer11102026.persistence.ScanRunEntity;
import com.lhakpa.stock_analyzer11102026.persistence.ScanRunRepository;
import com.lhakpa.stock_analyzer11102026.provider.UniverseProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoFundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoInstitutionalDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoMarketDataProvider;
import com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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
                if (f.get(e) == null) { // like JPA: an id is assigned once, on the first save
                    f.set(e, ids.getAndIncrement());
                }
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
        p.setPriceFilterEnabled(true);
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
        narrow.setPriceFilterEnabled(true);
        narrow.setMinPrice(20.0);
        narrow.setMaxPrice(30.0);
        ScanProperties unbounded = defaultScan();
        unbounded.setPriceFilterEnabled(true);
        unbounded.setMinPrice(null);
        unbounded.setMaxPrice(null);
        narrow.setMinCanSlim(0.0);
        unbounded.setMinCanSlim(0.0);
        UniverseProvider universe = universe(List.of("AAPL", "MSFT", "GOOG", "NVDA", "INTC"));

        int narrowCount = service(universe, narrow).scan("MANUAL").getCandidateCount();
        int unboundedCount = service(universe, unbounded).scan("MANUAL").getCandidateCount();

        assertThat(unboundedCount).isGreaterThan(narrowCount);
    }

    /**
     * The demo AMD profile under two made-up tickers (scans validate tickers, so 1 to 5 letters), with every price scaled so the last close is $10 (LOW) or
     * $500 (HIGH). Volume is scaled the other way, so dollar volume and every score stay the same as AMD's.
     */
    static double cents(double price) {
        return Math.round(price * 100) / 100.0;
    }

    ScanService scaledAmdService(ScanProperties scan) {
        java.util.Map<String, Double> lastClose = java.util.Map.of("LOW", 10.0, "HIGH", 500.0);
        DemoMarketDataProvider demo = new DemoMarketDataProvider(CLOCK);
        var market = new com.lhakpa.stock_analyzer11102026.provider.MarketDataProvider() {
            @Override
            public com.lhakpa.stock_analyzer11102026.domain.PriceSeries dailyBars(String symbol, LocalDate from,
                                                                               LocalDate to) {
                Double target = lastClose.get(symbol);
                var base = demo.dailyBars(target == null ? symbol : "AMD", from, to);
                if (target == null) {
                    return base;
                }
                double k = target / base.bars().get(base.bars().size() - 1).close();
                List<PriceBar> scaled = base.bars().stream().map(b -> new PriceBar(b.date(), cents(b.open() * k),
                        cents(b.high() * k), cents(b.low() * k), cents(b.close() * k), Math.round(b.volume() / k)))
                        .toList();
                return new com.lhakpa.stock_analyzer11102026.domain.PriceSeries(symbol, base.timeframe(), scaled,
                        base.source());
            }

            @Override
            public String name() {
                return demo.name();
            }
        };
        DemoFundamentalsProvider demoFundamentals = new DemoFundamentalsProvider(CLOCK);
        var fundamentals = new com.lhakpa.stock_analyzer11102026.provider.FundamentalsProvider() {
            @Override
            public com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot fundamentals(String ticker) {
                return demoFundamentals.fundamentals(lastClose.containsKey(ticker) ? "AMD" : ticker);
            }

            @Override
            public String name() {
                return demoFundamentals.name();
            }
        };
        DemoInstitutionalDataProvider demoHoldings = new DemoInstitutionalDataProvider(CLOCK);
        var holdings = new com.lhakpa.stock_analyzer11102026.provider.InstitutionalDataProvider() {
            @Override
            public java.util.Optional<com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary> holdings(
                    String ticker) {
                return demoHoldings.holdings(lastClose.containsKey(ticker) ? "AMD" : ticker);
            }

            @Override
            public String name() {
                return demoHoldings.name();
            }
        };
        AnalysisService analysis = new AnalysisService(new ProviderGateway(market, fundamentals, holdings),
                new ScoringProperties(), mock(com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunRepository.class),
                CLOCK, "DEMO", List.of("SPY", "QQQ"));
        return new ScanService(analysis, universe(List.of("LOW", "HIGH")), scan, new ScoringProperties(), runs,
                candidates, CLOCK, "DEMO");
    }

    @Test
    void defaultSettingsScanATenDollarAndAFiveHundredDollarStock() {
        ScanRunEntity run = scaledAmdService(new ScanProperties()).scan("MANUAL");

        ArgumentCaptor<List<ScanCandidateEntity>> captor = ArgumentCaptor.forClass(List.class);
        verify(candidates).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(ScanCandidateEntity::getTicker)
                .containsExactlyInAnyOrder("LOW", "HIGH");
        assertThat(captor.getValue()).extracting(ScanCandidateEntity::getLastPrice)
                .containsExactlyInAnyOrder(10.0, 500.0);
        assertThat(run.getSkippedCount()).isZero();
    }

    @Test
    void theOptionalPriceFilterStillSkipsBothWhenSwitchedOn() {
        ScanProperties on = new ScanProperties();
        on.setPriceFilterEnabled(true);
        ScanRunEntity run = scaledAmdService(on).scan("MANUAL");

        assertThat(run.getCandidateCount()).isZero();
        assertThat(run.getSkippedCount()).isEqualTo(2);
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

    static ScanRunEntity runRow(long id, String status, String startedAt) {
        ScanRunEntity e = new ScanRunEntity("MANUAL", "DEMO", Instant.parse(startedAt));
        if ("COMPLETED".equals(status)) {
            e.complete(6, 6, 1, 5, Instant.parse(startedAt).plusSeconds(60));
        } else if ("FAILED".equals(status)) {
            e.fail("provider down", Instant.parse(startedAt).plusSeconds(60));
        }
        try {
            var f = ScanRunEntity.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(e, id);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        return e;
    }

    void stubRadar(ScanRunEntity newest, ScanRunEntity newestCompleted) {
        when(runs.findTopByOrderByStartedAtDesc()).thenReturn(java.util.Optional.ofNullable(newest));
        when(runs.findTopByStatusOrderByStartedAtDesc("COMPLETED"))
                .thenReturn(java.util.Optional.ofNullable(newestCompleted));
    }

    @Test
    void radarKeepsCompletedResultsWhileANewerScanRuns() {
        ScanRunEntity done = runRow(1, "COMPLETED", "2026-11-09T21:00:00Z");
        stubRadar(runRow(2, "RUNNING", "2026-11-10T21:00:00Z"), done);
        ScanCandidateEntity amd = new ScanCandidateEntity(1L, "AMD", "AMD Inc", "WATCHLIST", 1, 70, 60, 5, 90,
                "FAVORABLE", 30.0, LocalDate.of(2026, 11, 9), 31.0, 28.0, 2.0, null, "r", CLOCK.instant());
        when(candidates.findByScanRunIdOrderByRankAsc(1L)).thenReturn(List.of(amd));

        ScanService.RadarResponse r = service(universe(List.of("AAPL")), defaultScan()).latestRadar().orElseThrow();

        assertThat(r.run().id()).isEqualTo(1L);
        assertThat(r.run().status()).isEqualTo("COMPLETED");
        assertThat(r.candidates()).extracting(CandidateView::ticker).containsExactly("AMD");
        assertThat(r.latest().id()).isEqualTo(2L);
        assertThat(r.latest().status()).isEqualTo("RUNNING");
    }

    @Test
    void radarShowsANewerFailedScanAboveTheCompletedResults() {
        stubRadar(runRow(2, "FAILED", "2026-11-10T21:00:00Z"), runRow(1, "COMPLETED", "2026-11-09T21:00:00Z"));

        ScanService.RadarResponse r = service(universe(List.of("AAPL")), defaultScan()).latestRadar().orElseThrow();

        assertThat(r.run().id()).isEqualTo(1L);
        assertThat(r.latest().status()).isEqualTo("FAILED");
        assertThat(r.latest().errorMessage()).isEqualTo("provider down");
    }

    @Test
    void radarHasNoLatestWhenTheNewestRunIsTheCompletedOne() {
        ScanRunEntity done = runRow(3, "COMPLETED", "2026-11-10T21:00:00Z");
        stubRadar(done, done);

        ScanService.RadarResponse r = service(universe(List.of("AAPL")), defaultScan()).latestRadar().orElseThrow();

        assertThat(r.run().id()).isEqualTo(3L);
        assertThat(r.latest()).isNull();
    }

    @Test
    void radarShowsAFirstScanStillRunningBeforeAnyHasCompleted() {
        stubRadar(runRow(1, "RUNNING", "2026-11-10T21:00:00Z"), null);

        ScanService.RadarResponse r = service(universe(List.of("AAPL")), defaultScan()).latestRadar().orElseThrow();

        assertThat(r.run()).isNull();
        assertThat(r.candidates()).isEmpty();
        assertThat(r.latest().status()).isEqualTo("RUNNING");
        assertThat(r.regime()).isNotNull();
    }

    @Test
    void startupMarksLeftoverRunningScansFailed() {
        ScanRunEntity a = runRow(4, "RUNNING", "2026-11-10T20:00:00Z");
        ScanRunEntity b = runRow(5, "RUNNING", "2026-11-10T20:30:00Z");
        when(runs.findByStatus("RUNNING")).thenReturn(List.of(a, b));

        int n = service(universe(List.of("AAPL")), defaultScan()).failInterruptedRuns();

        assertThat(n).isEqualTo(2);
        assertThat(List.of(a, b)).allSatisfy(e -> {
            assertThat(e.getStatus()).isEqualTo("FAILED");
            assertThat(e.getErrorMessage()).isEqualTo("Interrupted by restart");
            assertThat(e.getFinishedAt()).isEqualTo(CLOCK.instant());
        });
        verify(runs).saveAll(List.of(a, b));
    }

    @Test
    void startupCleanupIsANoOpWithoutRunningScans() {
        when(runs.findByStatus("RUNNING")).thenReturn(List.of());
        assertThat(service(universe(List.of("AAPL")), defaultScan()).failInterruptedRuns()).isZero();
        verify(runs, never()).saveAll(any());
    }

    @Test
    void secondScanIsRejectedWhileOneRunsAndANewOneStartsAfterSuccess() throws Exception {
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        UniverseProvider slow = new UniverseProvider() {
            @Override
            public List<String> tickers() {
                entered.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return List.of("AAPL");
            }

            @Override
            public String name() {
                return "Slow universe";
            }
        };
        ScanService service = service(slow, defaultScan());
        Thread first = new Thread(() -> service.scan("SCHEDULED"));
        first.start();
        assertThat(entered.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        assertThat(service.isScanning()).isTrue();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.scan("MANUAL"))
                .isInstanceOf(ScanService.ScanInProgressException.class)
                .hasMessageContaining("already running");
        org.assertj.core.api.Assertions.assertThatThrownBy(service::claim)
                .isInstanceOf(ScanService.ScanInProgressException.class);

        release.countDown();
        first.join(30_000);
        assertThat(service.isScanning()).isFalse();
        assertThat(service.scan("MANUAL").getStatus()).isEqualTo("COMPLETED");
    }

    @Test
    void aNewScanCanStartAfterAFailedOne() {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        UniverseProvider flaky = new UniverseProvider() {
            @Override
            public List<String> tickers() {
                if (calls.getAndIncrement() == 0) {
                    throw new com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException("no universe");
                }
                return List.of("AAPL");
            }

            @Override
            public String name() {
                return "Flaky universe";
            }
        };
        ScanService service = service(flaky, defaultScan());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.scan("SCHEDULED"))
                .isInstanceOf(com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException.class);

        assertThat(service.isScanning()).isFalse();
        assertThat(service.scan("MANUAL").getStatus()).isEqualTo("COMPLETED");
    }

    @Test
    void claimedSlotIsReleasedByRunClaimedAndByRelease() {
        ScanService service = service(universe(List.of("AAPL")), defaultScan());
        service.claim();
        assertThat(service.isScanning()).isTrue();
        service.release();
        assertThat(service.isScanning()).isFalse();

        service.claim();
        assertThat(service.runClaimed("MANUAL").getStatus()).isEqualTo("COMPLETED");
        assertThat(service.isScanning()).isFalse();
    }

    static JdbcTemplate migratedH2() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:pick-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        // the run repository is mocked (ids from 1); give the snapshot FK real scan_run rows
        for (long id = 1; id <= 3; id++) {
            jdbc.update("INSERT INTO scan_run (id, status, trigger_source, data_mode, started_at) "
                    + "VALUES (?, 'RUNNING', 'MANUAL', 'DEMO', CURRENT_TIMESTAMP)", id);
        }
        return jdbc;
    }

    ScanService serviceWithReports(PickReportStore store) {
        ProviderGateway gateway = new ProviderGateway(new DemoMarketDataProvider(CLOCK),
                new DemoFundamentalsProvider(CLOCK), new DemoInstitutionalDataProvider(CLOCK));
        AnalysisService analysis = new AnalysisService(gateway, new ScoringProperties(),
                mock(com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunRepository.class), CLOCK, "DEMO",
                List.of("SPY", "QQQ"));
        return new ScanService(analysis, new com.lhakpa.stock_analyzer11102026.provider.demo.DemoUniverseProvider(),
                null, null, null, store, new ScanProperties(), new ScoringProperties(), runs, candidates, CLOCK, "DEMO");
    }

    @Test
    void scanSavesAPickReportSnapshotOfWhatItSawForEachCandidate() {
        PickReportStore store = new PickReportStore(migratedH2());
        ScanService service = serviceWithReports(store);

        ScanRunEntity run = service.scan("MANUAL");

        assertThat(run.getStatus()).isEqualTo("COMPLETED");
        String raw = service.pickReport(run.getId(), "amd").orElseThrow();
        var snap = tools.jackson.databind.json.JsonMapper.builder().build().readTree(raw);
        assertThat(snap.path("ticker").asString()).isEqualTo("AMD");
        assertThat(snap.path("scanRunId").asLong()).isEqualTo(run.getId());
        assertThat(snap.path("scanDate").asString()).isEqualTo("2026-11-10");
        assertThat(snap.path("report").path("ticker").asString()).isEqualTo("AMD");
        assertThat(snap.path("report").path("tradeSetup").isObject()).isTrue();
        int bars = snap.path("bars").size();
        assertThat(bars).isBetween(1, PickReportSnapshot.BARS);
        assertThat(snap.path("bars").get(bars - 1).path("date").asString())
                .isEqualTo(snap.path("report").path("asOf").asString());
        assertThat(snap.path("smaShort").size()).isEqualTo(bars);
        assertThat(snap.path("smaLong").size()).isEqualTo(bars);
        assertThat(snap.path("maLongPeriod").asInt()).isEqualTo(200);
        assertThat(snap.path("benchmarkSymbol").asString()).isEqualTo("SPY");
        assertThat(snap.path("benchmark").size()).isEqualTo(bars);
        assertThat(snap.path("quarters").size()).isBetween(1, PickReportSnapshot.QUARTERS);
        snap.path("quarters").forEach(q ->
                assertThat(LocalDate.parse(q.path("filed").asString())).isBeforeOrEqualTo(LocalDate.of(2026, 11, 10)));
    }

    @Test
    void aSnapshotThatCannotBeSavedNeverFailsTheScanOrItsCandidate() {
        PickReportStore broken = mock(PickReportStore.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("disk full"))
                .when(broken).save(org.mockito.ArgumentMatchers.anyLong(), any(), any(), any());

        ScanRunEntity run = serviceWithReports(broken).scan("MANUAL");

        assertThat(run.getStatus()).isEqualTo("COMPLETED");
        ArgumentCaptor<List<ScanCandidateEntity>> captor = ArgumentCaptor.forClass(List.class);
        verify(candidates).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(ScanCandidateEntity::getTicker).containsExactly("AMD");
        verify(broken).save(eq(run.getId()), eq("AMD"), any(), any());
    }

    @Test
    void olderScanWithoutASnapshotHasNoPickReport() {
        PickReportStore store = new PickReportStore(migratedH2());
        assertThat(serviceWithReports(store).pickReport(2L, "AMD")).isEmpty();
        assertThat(service(universe(List.of("AAPL")), defaultScan()).pickReport(2L, "AMD")).isEmpty();
    }

    @Test
    void storedUniverseCapKeepsTheMostLiquidSymbolsNotTheFirstAlphabetically() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:scan-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        PriceBarStore bars = new PriceBarStore(new JdbcTemplate(ds));
        List<String> sp = IntStream.range(0, 300).mapToObj(i -> String.format("S%03d", i)).toList(); // alphabetical
        // the most liquid names sit at the end of the alphabet; S000 trades thinly
        storeBars(bars, "S297", 3_000_000);
        storeBars(bars, "S298", 5_000_000);
        storeBars(bars, "S299", 4_000_000);
        storeBars(bars, "S000", 1_000);
        UniverseCatalog catalog = mock(UniverseCatalog.class);
        when(catalog.isStored("SP500")).thenReturn(true);
        when(catalog.symbols("SP500")).thenReturn(sp);
        AnalysisService analysis = mock(AnalysisService.class);
        when(analysis.analyzeWithInputs(any(), any())).thenThrow(new IllegalStateException("analysis not under test"));
        ScanProperties scan = defaultScan();
        scan.setUniverse("SP500");
        scan.setUniverseMax(3);

        ScanRunEntity run = new ScanService(analysis, universe(List.of()), catalog, null, bars, scan,
                new ScoringProperties(), runs, candidates, CLOCK, "DEMO").scan("test");

        verify(analysis).analyzeWithInputs("S298", Timeframe.DAILY);
        verify(analysis).analyzeWithInputs("S299", Timeframe.DAILY);
        verify(analysis).analyzeWithInputs("S297", Timeframe.DAILY);
        verify(analysis, never()).analyzeWithInputs(eq("S000"), any());
        verify(analysis, never()).analyzeWithInputs(eq("S001"), any());
        assertThat(run.getUniverseSize()).isEqualTo(3);
    }

    static void storeBars(PriceBarStore bars, String symbol, long volume) {
        List<PriceBar> out = new java.util.ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 1);
        for (int i = 0; i < 60; i++) {
            out.add(new PriceBar(d.plusDays(i), 50, 51, 49, 50, volume));
        }
        bars.insert(symbol, out, "test", "iex", Instant.EPOCH);
    }

    @Test
    void scanCountsStocksWithoutEnoughDataAndTheirMostCommonReason() {
        ProviderGateway gateway = new ProviderGateway(new DemoMarketDataProvider(CLOCK),
                new com.lhakpa.stock_analyzer11102026.provider.FundamentalsProvider() {
                    @Override
                    public com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot fundamentals(String t) {
                        throw new com.lhakpa.stock_analyzer11102026.provider.ProviderNotConfiguredException(
                                "SEC_USER_AGENT", "set SEC_USER_AGENT");
                    }

                    @Override
                    public String name() {
                        return "SEC EDGAR";
                    }
                }, InsufficientDataCauseTest.NO_13F); // live mode has no 13F source
        AnalysisService analysis = new AnalysisService(gateway, new ScoringProperties(),
                mock(com.lhakpa.stock_analyzer11102026.persistence.AnalysisRunRepository.class), CLOCK, "DEMO",
                List.of("SPY", "QQQ"));
        ScanService s = new ScanService(analysis, universe(List.of("AAPL", "MSFT", "ZZZZ")), defaultScan(),
                new ScoringProperties(), runs, candidates, CLOCK, "DEMO");

        ScanRunEntity run = s.scan("MANUAL");

        assertThat(run.getStatus()).isEqualTo("COMPLETED");
        assertThat(run.getInsufficientDataCount()).isEqualTo(3);
        assertThat(run.getInsufficientDataTopReason())
                .isEqualTo("SEC earnings data failed because SEC_USER_AGENT is not set");
        assertThat(run.getInsufficientDataTopCount()).isEqualTo(2);
        assertThat(ScanRunView.from(run).insufficientDataCount()).isEqualTo(3);
    }

    @Test
    void scanWithEnoughDataReportsNoDataGaps() {
        ScanRunEntity run = service(universe(List.of("AAPL", "MSFT")), defaultScan()).scan("MANUAL");

        assertThat(run.getInsufficientDataCount()).isZero();
        assertThat(run.getInsufficientDataTopReason()).isNull();
    }
}
