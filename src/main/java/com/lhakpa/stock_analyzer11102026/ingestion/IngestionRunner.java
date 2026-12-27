package com.lhakpa.stock_analyzer11102026.ingestion;

import com.lhakpa.stock_analyzer11102026.config.IngestionProperties;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceHistoryIngestionService.RunSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs ingestion asynchronously with a single-flight guard (one run at a time), on demand or on the
 * configured post-close schedule. Unavailable in DEMO mode so synthetic bars never enter the store.
 */
public class IngestionRunner {

    @FunctionalInterface
    public interface Ingestor {
        RunSummary ingestAll(List<String> symbols);
    }

    /** Extra symbols for default runs (e.g. Alpaca liquid-stock universe); resolved when a run starts. */
    @FunctionalInterface
    public interface UniverseSource {
        List<String> symbols();
    }

    public record Status(boolean available, boolean running, Instant lastStartedAt, Instant lastFinishedAt,
                         RunSummary lastSummary, String lastError, String universeError) { }

    private static final Logger log = LoggerFactory.getLogger(IngestionRunner.class);

    private final Ingestor ingestor;
    private final IngestionProperties props;
    private final List<String> benchmarks;
    private final Executor executor;
    private final UniverseSource universe;
    private final List<Runnable> afterSuccessfulRun;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Instant lastStartedAt;
    private volatile Instant lastFinishedAt;
    private volatile RunSummary lastSummary;
    private volatile String lastError;
    private volatile String universeError;
    private volatile UniverseSource extra;

    public IngestionRunner(Ingestor ingestor, IngestionProperties props, List<String> benchmarks, Executor executor) {
        this(ingestor, props, benchmarks, executor, null);
    }

    public IngestionRunner(Ingestor ingestor, IngestionProperties props, List<String> benchmarks, Executor executor,
                           UniverseSource universe) {
        this(ingestor, props, benchmarks, executor, universe, (Runnable) null);
    }

    /**
     * @param afterSuccessfulRun optional work to run once a run completes without error (e.g. the
     *                           end-of-day watchlist check); its failures are logged, never reported
     *                           as an ingestion failure
     */
    public IngestionRunner(Ingestor ingestor, IngestionProperties props, List<String> benchmarks, Executor executor,
                           UniverseSource universe, Runnable afterSuccessfulRun) {
        this(ingestor, props, benchmarks, executor, universe,
                afterSuccessfulRun == null ? List.<Runnable>of() : List.of(afterSuccessfulRun));
    }

    public IngestionRunner(Ingestor ingestor, IngestionProperties props, List<String> benchmarks, Executor executor,
                           UniverseSource universe, List<Runnable> afterSuccessfulRun) {
        // steps run in order after a successful run, each isolated from the others' failures
        this.ingestor = ingestor;
        this.props = props;
        this.benchmarks = benchmarks;
        this.executor = executor;
        this.universe = universe;
        this.afterSuccessfulRun = afterSuccessfulRun;
    }

    public boolean available() {
        return ingestor != null;
    }

    public List<String> defaultSymbols() {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        benchmarks.forEach(s -> out.add(normalize(s)));
        props.getSymbols().forEach(s -> out.add(normalize(s)));
        out.remove("");
        return new ArrayList<>(out);
    }

    /** @return false if a run is already in progress */
    public boolean trigger(List<String> symbols) {
        if (!available()) {
            throw new IllegalStateException("Price ingestion requires LIVE data mode");
        }
        if (!running.compareAndSet(false, true)) {
            return false;
        }
        boolean useDefaults = symbols == null || symbols.isEmpty();
        List<String> explicit = useDefaults ? List.of()
                : symbols.stream().map(IngestionRunner::normalize).filter(s -> !s.isEmpty()).distinct().toList();
        lastStartedAt = Instant.now();
        try {
            executor.execute(() -> run(useDefaults ? resolveDefaults() : explicit));
        } catch (RuntimeException e) {
            running.set(false);
            throw e;
        }
        return true;
    }

    /**
     * Extra symbols for default runs that do not change the scan's universe, such as recent Radar picks, so the
     * scoreboard keeps getting their prices. Their failure is logged and the run goes on without them.
     */
    public void alsoDownload(UniverseSource extra) {
        this.extra = extra;
    }

    private List<String> resolveDefaults() {
        LinkedHashSet<String> out = new LinkedHashSet<>(defaultSymbols());
        universeError = null;
        if (universe != null) {
            try {
                universe.symbols().forEach(s -> out.add(normalize(s)));
            } catch (RuntimeException e) {
                universeError = e.getClass().getSimpleName() + ": " + e.getMessage();
                log.warn("ingestion universe unavailable, continuing with defaults: {}", universeError);
            }
        }
        UniverseSource more = extra;
        if (more != null) {
            try {
                more.symbols().forEach(s -> out.add(normalize(s)));
            } catch (RuntimeException e) {
                log.warn("recent Radar picks unavailable for ingestion, continuing without them: {}", e.getMessage());
            }
        }
        out.remove("");
        return new ArrayList<>(out);
    }

    private void run(List<String> symbols) {
        try {
            lastSummary = ingestor.ingestAll(symbols);
            lastError = null;
            runAfterHook();
        } catch (RuntimeException e) {
            lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.error("price ingestion run failed", e);
        } finally {
            lastFinishedAt = Instant.now();
            running.set(false);
        }
    }

    /** Each step runs even when an earlier one fails; failures are logged, never reported as ingestion failures. */
    private void runAfterHook() {
        for (Runnable step : afterSuccessfulRun) {
            try {
                step.run();
            } catch (RuntimeException e) {
                log.error("post-ingestion task failed", e);
            }
        }
    }

    @Scheduled(cron = "${app.ingestion.cron:0 15 17 * * MON-FRI}", zone = "${app.ingestion.timezone:America/New_York}")
    public void scheduled() {
        if (!props.isEnabled() || !available()) {
            return;
        }
        if (!trigger(List.of())) {
            log.info("scheduled ingestion skipped: previous run still in progress");
        }
    }

    public Status status() {
        return new Status(available(), running.get(), lastStartedAt, lastFinishedAt, lastSummary, lastError,
                universeError);
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }
}
