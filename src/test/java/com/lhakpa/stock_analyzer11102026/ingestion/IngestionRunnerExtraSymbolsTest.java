package com.lhakpa.stock_analyzer11102026.ingestion;

import com.lhakpa.stock_analyzer11102026.config.IngestionProperties;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceHistoryIngestionService.RunSummary;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 13A: default runs also download recent Radar picks, without changing the scan's universe. */
class IngestionRunnerExtraSymbolsTest {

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
