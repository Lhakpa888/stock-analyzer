package com.lhakpa.stock_analyzer11102026.application;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PickReportStoreTest {

    @Test
    void savesAndReadsOneSnapshotPerRunAndTicker() {
        PickReportStore store = new PickReportStore(ScanServiceTest.migratedH2());
        store.save(1, "AMD", "{\"ticker\":\"AMD\"}", Instant.parse("2026-11-10T21:00:00Z"));
        store.save(2, "AMD", "{\"ticker\":\"AMD\",\"run\":2}", Instant.parse("2026-11-11T21:00:00Z"));

        assertThat(store.find(1, "AMD")).contains("{\"ticker\":\"AMD\"}");
        assertThat(store.find(2, "AMD")).contains("{\"ticker\":\"AMD\",\"run\":2}");
        assertThat(store.find(3, "AMD")).isEmpty();
        assertThat(store.find(1, "NVDA")).isEmpty();
        assertThatThrownBy(() -> store.save(1, "AMD", "{}", Instant.now()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aSnapshotNeedsAnExistingScanRun() {
        PickReportStore store = new PickReportStore(ScanServiceTest.migratedH2());
        assertThatThrownBy(() -> store.save(999, "AMD", "{}", Instant.now()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
