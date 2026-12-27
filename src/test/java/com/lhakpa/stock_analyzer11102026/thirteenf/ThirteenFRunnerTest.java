package com.lhakpa.stock_analyzer11102026.thirteenf;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ThirteenFRunnerTest {

    final List<String> runs = new ArrayList<>();

    ThirteenFRunner.Job job() {
        return cik -> {
            runs.add(cik == null ? "ALL" : cik);
            return new ThirteenFLoader.Summary(1, 0, 2, 3, List.of());
        };
    }

    @Test
    void runsInTheBackgroundAndRecordsTheSummary() {
        ThirteenFRunner r = new ThirteenFRunner(job(), Runnable::run);
        assertThat(r.trigger(null)).isTrue();
        assertThat(runs).containsExactly("ALL");
        assertThat(r.status().running()).isFalse();
        assertThat(r.status().lastSummary().filingsLoaded()).isEqualTo(2);
        assertThat(r.trigger("0001067983")).isTrue();
        assertThat(runs).containsExactly("ALL", "0001067983");
    }

    @Test
    void onlyOneLoadAtATime() {
        List<Runnable> queued = new ArrayList<>();
        Executor deferred = queued::add;
        ThirteenFRunner r = new ThirteenFRunner(job(), deferred);
        assertThat(r.trigger(null)).isTrue();
        assertThat(r.trigger(null)).isFalse();
        queued.get(0).run();
        assertThat(r.status().running()).isFalse();
        assertThat(r.trigger(null)).isTrue();
    }

    @Test
    void failureIsRecordedAndReleasesTheGuard() {
        ThirteenFRunner r = new ThirteenFRunner(cik -> { throw new IllegalStateException("SEC down"); }, Runnable::run);
        r.trigger(null);
        assertThat(r.status().lastError()).contains("SEC down");
        assertThat(r.status().running()).isFalse();
    }

    @Test
    void unavailableWithoutLiveData() {
        ThirteenFRunner r = new ThirteenFRunner(null, Runnable::run);
        assertThat(r.available()).isFalse();
        assertThatThrownBy(() -> r.trigger(null)).isInstanceOf(IllegalStateException.class).hasMessageContaining("LIVE");
    }
}
