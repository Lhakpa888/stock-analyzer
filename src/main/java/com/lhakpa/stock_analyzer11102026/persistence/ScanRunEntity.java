package com.lhakpa.stock_analyzer11102026.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** One execution of the daily opportunity scan. */
@Entity
@Table(name = "scan_run")
public class ScanRunEntity {

    public enum Status { RUNNING, COMPLETED, FAILED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "trigger_source", nullable = false, length = 16)
    private String triggerSource;

    @Column(name = "data_mode", nullable = false, length = 8)
    private String dataMode;

    @Column(name = "universe", nullable = false, length = 32)
    private String universe = "ALPACA_LIQUID";

    @Column(name = "universe_size", nullable = false)
    private int universeSize;

    @Column(name = "analyzed_count", nullable = false)
    private int analyzedCount;

    @Column(name = "candidate_count", nullable = false)
    private int candidateCount;

    @Column(name = "skipped_count", nullable = false)
    private int skippedCount;

    @Column(name = "error_message", length = 2000)
    private String errorMessage;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "insufficient_data_count", nullable = false)
    private int insufficientDataCount;

    @Column(name = "insufficient_data_top_reason", length = 500)
    private String insufficientDataTopReason;

    @Column(name = "insufficient_data_top_count", nullable = false)
    private int insufficientDataTopCount;

    protected ScanRunEntity() {
    }

    public ScanRunEntity(String triggerSource, String dataMode, Instant startedAt) {
        this.status = Status.RUNNING.name();
        this.triggerSource = triggerSource;
        this.dataMode = dataMode;
        this.startedAt = startedAt;
    }

    public void setUniverse(String universe) {
        this.universe = universe;
    }

    public void complete(int universeSize, int analyzed, int candidates, int skipped, Instant finishedAt) {
        this.status = Status.COMPLETED.name();
        this.universeSize = universeSize;
        this.analyzedCount = analyzed;
        this.candidateCount = candidates;
        this.skippedCount = skipped;
        this.finishedAt = finishedAt;
    }

    /** Analyzed stocks that lacked enough data, and the most common reason with its count. */
    public void dataGaps(int count, String topReason, int topCount) {
        this.insufficientDataCount = count;
        this.insufficientDataTopReason = topReason == null || topReason.length() <= 500 ? topReason
                : topReason.substring(0, 500);
        this.insufficientDataTopCount = topCount;
    }

    public void fail(String message, Instant finishedAt) {
        this.status = Status.FAILED.name();
        this.errorMessage = message == null ? null : message.substring(0, Math.min(message.length(), 2000));
        this.finishedAt = finishedAt;
    }

    public Long getId() { return id; }
    public String getStatus() { return status; }
    public String getTriggerSource() { return triggerSource; }
    public String getDataMode() { return dataMode; }
    public String getUniverse() { return universe; }
    public int getUniverseSize() { return universeSize; }
    public int getAnalyzedCount() { return analyzedCount; }
    public int getCandidateCount() { return candidateCount; }
    public int getSkippedCount() { return skippedCount; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public int getInsufficientDataCount() { return insufficientDataCount; }
    public String getInsufficientDataTopReason() { return insufficientDataTopReason; }
    public int getInsufficientDataTopCount() { return insufficientDataTopCount; }
}
