package com.lhakpa.stock_analyzer11102026.provider.support;

import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResilientExecutorTest {

    final List<Long> sleeps = new ArrayList<>();
    final AtomicLong now = new AtomicLong();

    ResilientExecutor executor(int attempts, Duration minInterval) {
        return new ResilientExecutor("test", attempts, Duration.ofMillis(100), minInterval, ms -> {
            sleeps.add(ms);
            now.addAndGet(ms * 1_000_000);
        }, now::get);
    }

    @Test
    void retriesTransientFailuresThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        String r = executor(3, Duration.ZERO).call(() -> {
            if (calls.incrementAndGet() < 3) {
                throw new TransientProviderException("503", null);
            }
            return "ok";
        });
        assertThat(r).isEqualTo("ok");
        assertThat(calls.get()).isEqualTo(3);
        assertThat(sleeps).containsExactly(100L, 200L);
    }

    @Test
    void exhaustedRetriesBecomeProviderUnavailable() {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> executor(2, Duration.ZERO).call(() -> {
            calls.incrementAndGet();
            throw new TransientProviderException("down", null);
        })).isInstanceOf(ProviderUnavailableException.class).hasMessageContaining("test");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void nonTransientErrorsAreNotRetried() {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> executor(3, Duration.ZERO).call(() -> {
            calls.incrementAndGet();
            throw new TickerNotFoundException("ZZZZ", "test");
        })).isInstanceOf(TickerNotFoundException.class);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void enforcesMinimumIntervalBetweenCalls() {
        ResilientExecutor ex = executor(1, Duration.ofMillis(100));
        ex.call(() -> 1);
        ex.call(() -> 2);
        assertThat(sleeps).containsExactly(100L);
    }
}
