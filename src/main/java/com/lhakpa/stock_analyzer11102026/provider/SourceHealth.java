package com.lhakpa.stock_analyzer11102026.provider;

import java.time.Clock;
import java.time.Instant;

/**
 * Last success and last failure of one external data source, for the Ingestion tab's data check.
 * Holds no setting values: {@code configured} only says whether the required setting is filled in.
 */
public final class SourceHealth {

    public record Snapshot(String source, boolean configured, String requiredSetting, Instant lastSuccessAt,
                           String lastError, Instant lastErrorAt) {
    }

    private final String source;
    private final String requiredSetting;
    private final boolean configured;
    private final Clock clock;
    private volatile Instant lastSuccessAt;
    private volatile String lastError;
    private volatile Instant lastErrorAt;

    public SourceHealth(String source, String requiredSetting, boolean configured, Clock clock) {
        this.source = source;
        this.requiredSetting = requiredSetting;
        this.configured = configured;
        this.clock = clock;
    }

    public void success() {
        lastSuccessAt = clock.instant();
    }

    public synchronized void failure(String message) {
        lastError = message;
        lastErrorAt = clock.instant();
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return new Snapshot(source, configured, requiredSetting, lastSuccessAt, lastError, lastErrorAt);
        }
    }
}
