package com.lhakpa.stock_analyzer11102026.ingestion;

import com.lhakpa.stock_analyzer11102026.config.IngestionProperties;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceHistoryIngestionService.RunSummary;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IngestionRunnerTest {

    final List<List<String>> runs = new ArrayList<>();

    IngestionRunner.Ingestor recording() {
        return symbols -> {
            runs.add(symbols);
            return new RunSummary(symbols.size(), symbols.size(), 0, 0, 0, List.of());
        };
    }

    static IngestionProperties props(List<String> symbols) {
        IngestionProperties p = new IngestionProperties();
        p.setSymbols(symbols);
        return p;
    }

    @Test
    void defaultRunAppendsUniverseSymbolsResolvedAtRunTime() {
        IngestionRunner r = new IngestionRunner(recording(), props(List.of("msft")), List.of("SPY"), Runnable::run,
                () -> List.of("NVDA", "MSFT", "spy", "AAPL"));

        r.trigger(List.of());

        assertThat(runs).containsExactly(List.of("SPY", "MSFT", "NVDA", "AAPL"));
        assertThat(r.status().universeError()).isNull();
    }

    @Test
    void universeFailureStillIngestsDefaultsAndRecordsError() {
        IngestionRunner r = new IngestionRunner(recording(), props(List.of("msft")), List.of("SPY"), Runnable::run,
                () -> { throw new IllegalStateException("alpaca down"); });

        r.trigger(List.of());

        assertThat(runs).containsExactly(List.of("SPY", "MSFT"));
        assertThat(r.status().universeError()).contains("alpaca down");
    }

    @Test
    void explicitSymbolsDoNotConsultTheUniverse() {
        IngestionRunner r = new IngestionRunner(recording(), props(List.of()), List.of("SPY"), Runnable::run,
                () -> { throw new AssertionError("must not be called"); });

        r.trigger(List.of("aapl"));

        assertThat(runs).containsExactly(List.of("AAPL"));
    }

    @Test
    void defaultSymbolsAreBenchmarksPlusConfiguredWithoutDuplicates() {
        IngestionRunner r = new IngestionRunner(recording(), props(List.of("msft", "SPY", " nvda ")),
                List.of("SPY", "QQQ"), Runnable::run);

        assertThat(r.defaultSymbols()).containsExactly("SPY", "QQQ", "MSFT", "NVDA");
    }

    @Test
    void triggerRunsRequestedSymbolsAndRecordsLastSummary() {
        IngestionRunner r = new IngestionRunner(recording(), props(List.of()), List.of("SPY"), Runnable::run);

        assertThat(r.trigger(List.of("aapl"))).isTrue();

        assertThat(runs).containsExactly(List.of("AAPL"));
        assertThat(r.status().running()).isFalse();
        assertThat(r.status().lastSummary().requested()).isEqualTo(1);
    }

    @Test
    void secondTriggerWhileRunningIsRejected() {
        List<Runnable> queued = new ArrayList<>();
        Executor deferred = queued::add;
        IngestionRunner r = new IngestionRunner(recording(), props(List.of()), List.of("SPY"), deferred);

        assertThat(r.trigger(List.of())).isTrue();
        assertThat(r.status().running()).isTrue();
        assertThat(r.trigger(List.of())).isFalse();

        queued.get(0).run();
        assertThat(r.status().running()).isFalse();
        assertThat(runs).containsExactly(List.of("SPY"));
    }

    @Test
    void failedRunReleasesTheGuardAndRecordsError() {
        IngestionRunner r = new IngestionRunner(symbols -> { throw new IllegalStateException("db down"); },
                props(List.of()), List.of("SPY"), Runnable::run);

        r.trigger(List.of());

        assertThat(r.status().running()).isFalse();
        assertThat(r.status().lastError()).contains("db down");
        assertThat(r.trigger(List.of())).isTrue();
    }

    @Test
    void unavailableInDemoMode() {
        IngestionRunner r = new IngestionRunner(null, props(List.of()), List.of("SPY"), Runnable::run);

        assertThat(r.available()).isFalse();
        assertThatThrownBy(() -> r.trigger(List.of())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LIVE");
    }

    @Test
    void afterRunHookFiresOnlyAfterASuccessfulRun() {
        List<String> calls = new ArrayList<>();
        IngestionRunner ok = new IngestionRunner(recording(), props(List.of()), List.of("SPY"), Runnable::run,
                null, () -> calls.add("checked"));
        ok.trigger(List.of("AAPL"));
        assertThat(calls).containsExactly("checked");

        IngestionRunner failing = new IngestionRunner(symbols -> { throw new IllegalStateException("db down"); },
                props(List.of()), List.of("SPY"), Runnable::run, null, () -> calls.add("should not run"));
        failing.trigger(List.of());
        assertThat(calls).containsExactly("checked");
    }

    @Test
    void afterRunHookFailureDoesNotMarkTheIngestionFailed() {
        IngestionRunner r = new IngestionRunner(recording(), props(List.of()), List.of("SPY"), Runnable::run,
                null, () -> { throw new IllegalStateException("watchlist broke"); });
        r.trigger(List.of("AAPL"));
        assertThat(r.status().lastError()).isNull();
        assertThat(r.status().lastSummary().requested()).isEqualTo(1);
        assertThat(r.status().running()).isFalse();
    }

    @Test
    void defaultRunAlsoDownloadsRecentRadarPicks() {
        IngestionRunner r = new IngestionRunner(recording(), props(List.of("msft")), List.of("SPY"), Runnable::run,
                () -> List.of("NVDA"));
        r.alsoDownload(() -> List.of("pick1", "NVDA", "SPY"));

        r.trigger(List.of());

        assertThat(runs).containsExactly(List.of("SPY", "MSFT", "NVDA", "PICK1"));
    }

    @Test
    void recentPicksStillDownloadWhenTheUniverseFailsAndAPicksFailureDoesNotStopTheRun() {
        IngestionRunner r = new IngestionRunner(recording(), props(List.of()), List.of("SPY"), Runnable::run,
                () -> { throw new IllegalStateException("alpaca down"); });
        r.alsoDownload(() -> List.of("PICK1"));
        r.trigger(List.of());
        assertThat(runs).containsExactly(List.of("SPY", "PICK1"));

        runs.clear();
        IngestionRunner broken = new IngestionRunner(recording(), props(List.of()), List.of("SPY"), Runnable::run);
        broken.alsoDownload(() -> { throw new IllegalStateException("db down"); });
        broken.trigger(List.of());
        assertThat(runs).containsExactly(List.of("SPY"));
    }

    @Test
    void explicitSymbolsDoNotAddRecentPicks() {
        IngestionRunner r = new IngestionRunner(recording(), props(List.of()), List.of("SPY"), Runnable::run);
        r.alsoDownload(() -> { throw new AssertionError("must not be called"); });

        r.trigger(List.of("aapl"));

        assertThat(runs).containsExactly(List.of("AAPL"));
    }
}
