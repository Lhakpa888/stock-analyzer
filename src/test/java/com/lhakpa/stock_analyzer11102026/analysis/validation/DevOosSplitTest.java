package com.lhakpa.stock_analyzer11102026.analysis.validation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DevOosSplitTest {

    @Test
    @DisplayName("default cutoff sits at 70% of the effective data span")
    void defaultCutoff_seventyPercentOfSpan() {
        var cov = new UniverseResolver.Coverage(1, 1, 1, 0, List.of(),
                LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1));
        // requested range is wider than the data → clamp to data span
        LocalDate cut = DevOosSplit.defaultCutoff(LocalDate.of(1900, 1, 1), LocalDate.of(2099, 1, 1), cov);
        assertEquals(LocalDate.of(2020, 1, 1).plusDays((long) (3653 * 0.7)), cut);
    }

    @Test
    @DisplayName("default cutoff respects a requested range narrower than the data")
    void defaultCutoff_clampsToRequestedRange() {
        var cov = new UniverseResolver.Coverage(1, 1, 1, 0, List.of(),
                LocalDate.of(2010, 1, 1), LocalDate.of(2030, 1, 1));
        LocalDate cut = DevOosSplit.defaultCutoff(LocalDate.of(2020, 1, 1), LocalDate.of(2030, 1, 1), cov);
        assertEquals(LocalDate.of(2020, 1, 1).plusDays((long) (3653 * 0.7)), cut);
    }

    @Test
    @DisplayName("no usable span → no default cutoff")
    void defaultCutoff_unknownSpanIsNull() {
        assertNull(DevOosSplit.defaultCutoff(LocalDate.of(1900, 1, 1), LocalDate.of(2030, 1, 1), null));
        var empty = new UniverseResolver.Coverage(0, 0, 0, 0, List.of(), null, null);
        assertNull(DevOosSplit.defaultCutoff(null, null, empty));
    }

    @Test
    @DisplayName("a dev window crosses the cutoff only when its conservative calendar span reaches it")
    void crossesCutoff_perHorizon() {
        LocalDate cut = LocalDate.of(2025, 1, 1);
        LocalDate twentyDaysBefore = cut.minusDays(20);
        assertFalse(DevOosSplit.crossesCutoff(twentyDaysBefore, 5, cut));
        assertTrue(DevOosSplit.crossesCutoff(twentyDaysBefore, 21, cut));
        assertTrue(DevOosSplit.crossesCutoff(twentyDaysBefore, 63, cut));
        assertFalse(DevOosSplit.crossesCutoff(cut.minusDays(200), 63, cut));
        assertFalse(DevOosSplit.crossesCutoff(twentyDaysBefore, 63, null), "no cutoff → nothing to purge");
    }
}
