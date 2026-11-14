package com.lhakpa.stock_analyzer11102026.provider.support;

import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;

import java.time.Duration;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Executes provider calls with a minimum interval between calls (client-side rate limit) and exponential-backoff
 * retries for {@link TransientProviderException}. Other exceptions propagate immediately.
 */
public class ResilientExecutor {

    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final String provider;
    private final int maxAttempts;
    private final Duration backoff;
    private final long minIntervalNanos;
    private final Sleeper sleeper;
    private final LongSupplier nanoClock;
    private long lastCallNanos = Long.MIN_VALUE;

    public ResilientExecutor(String provider, int maxAttempts, Duration backoff, Duration minInterval, Sleeper sleeper,
                             LongSupplier nanoClock) {
        this.provider = provider;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.backoff = backoff;
        this.minIntervalNanos = minInterval.toNanos();
        this.sleeper = sleeper;
        this.nanoClock = nanoClock;
    }

    public static ResilientExecutor standard(String provider, int maxAttempts, Duration backoff, Duration minInterval) {
        return new ResilientExecutor(provider, maxAttempts, backoff, minInterval, Thread::sleep, System::nanoTime);
    }

    public <T> T call(Supplier<T> action) {
        TransientProviderException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            throttle();
            try {
                return action.get();
            } catch (TransientProviderException e) {
                last = e;
                if (attempt < maxAttempts) {
                    sleep(backoff.toMillis() << (attempt - 1));
                }
            }
        }
        throw new ProviderUnavailableException(
                provider + " unavailable after " + maxAttempts + " attempt(s): " + last.getMessage(), last);
    }

    private synchronized void throttle() {
        if (minIntervalNanos > 0 && lastCallNanos != Long.MIN_VALUE) {
            long wait = lastCallNanos + minIntervalNanos - nanoClock.getAsLong();
            if (wait > 0) {
                sleep(Duration.ofNanos(wait).toMillis());
            }
        }
        lastCallNanos = nanoClock.getAsLong();
    }

    private void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            sleeper.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderUnavailableException(provider + " call interrupted", e);
        }
    }
}
