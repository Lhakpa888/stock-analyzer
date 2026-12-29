package com.lhakpa.stock_analyzer11102026.thirteenf;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs 13F loads in the background, one at a time, on demand or weekly (new 13F filings arrive
 * up to 45 days after each quarter, so daily loading would add nothing). Unavailable in DEMO mode.
 */
public class ThirteenFRunner {

    /** Load all active managers ({@code cik == null}) or one manager. */
    @FunctionalInterface
    public interface Job {
        ThirteenFLoader.Summary run(String cik);
    }

    /** {@code unavailableReason} says why loading is off; null when {@code available}. */
    public record Status(boolean available, boolean running, Instant lastStartedAt, Instant lastFinishedAt,
                         ThirteenFLoader.Summary lastSummary, String lastError, String unavailableReason) { }

    private static final Logger log = LoggerFactory.getLogger(ThirteenFRunner.class);

    private final Job job;
    private final Executor executor;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Instant lastStartedAt;
    private volatile Instant lastFinishedAt;
    private volatile ThirteenFLoader.Summary lastSummary;
    private volatile String lastError;
    private final String unavailableReason;

    public ThirteenFRunner(Job job, Executor executor) {
        this(job, executor, null);
    }

    public ThirteenFRunner(Job job, Executor executor, String unavailableReason) {
        this.job = job;
        this.executor = executor;
        this.unavailableReason = job != null ? null
                : unavailableReason != null ? unavailableReason : "13F loading requires LIVE data mode and SEC_USER_AGENT";
    }

    /** Why loading is off, or null when it can run. */
    public String unavailableReason() {
        return unavailableReason;
    }

    public boolean available() {
        return job != null;
    }

    /** @return false when a load is already running */
    public boolean trigger(String cik) {
        if (!available()) {
            throw new IllegalStateException(unavailableReason);
        }
        if (!running.compareAndSet(false, true)) {
            return false;
        }
        lastStartedAt = Instant.now();
        try {
            executor.execute(() -> run(cik));
        } catch (RuntimeException e) {
            running.set(false);
            throw e;
        }
        return true;
    }

    private void run(String cik) {
        try {
            lastSummary = job.run(cik);
            lastError = null;
        } catch (RuntimeException e) {
            lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.error("13F load failed", e);
        } finally {
            lastFinishedAt = Instant.now();
            running.set(false);
        }
    }

    @Scheduled(cron = "${app.thirteenf.cron:0 0 8 * * SAT}", zone = "${app.thirteenf.timezone:America/New_York}")
    public void scheduled() {
        if (available() && !trigger(null)) {
            log.info("scheduled 13F load skipped: previous load still running");
        }
    }

    public Status status() {
        return new Status(available(), running.get(), lastStartedAt, lastFinishedAt, lastSummary, lastError,
                unavailableReason);
    }
}
