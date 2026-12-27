package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.persistence.ScanRunEntity;

import java.time.Instant;

public record ScanRunView(Long id, String status, String triggerSource, String dataMode, String universe,
                          int universeSize, int analyzedCount, int candidateCount, int skippedCount,
                          String errorMessage, Instant startedAt, Instant finishedAt,
                          int insufficientDataCount, String insufficientDataTopReason, int insufficientDataTopCount) {

    /** A run with no data-gap counts yet. */
    public ScanRunView(Long id, String status, String triggerSource, String dataMode, String universe,
                       int universeSize, int analyzedCount, int candidateCount, int skippedCount,
                       String errorMessage, Instant startedAt, Instant finishedAt) {
        this(id, status, triggerSource, dataMode, universe, universeSize, analyzedCount, candidateCount, skippedCount,
                errorMessage, startedAt, finishedAt, 0, null, 0);
    }

    public static ScanRunView from(ScanRunEntity e) {
        return new ScanRunView(e.getId(), e.getStatus(), e.getTriggerSource(), e.getDataMode(), e.getUniverse(),
                e.getUniverseSize(), e.getAnalyzedCount(), e.getCandidateCount(), e.getSkippedCount(),
                e.getErrorMessage(), e.getStartedAt(), e.getFinishedAt(), e.getInsufficientDataCount(),
                e.getInsufficientDataTopReason(), e.getInsufficientDataTopCount());
    }
}
