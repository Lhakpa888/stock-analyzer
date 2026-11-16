package com.lhakpa.stock_analyzer11102026.analysis.validation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ForwardStatsTest {

    @Test
    void emptyAccumulatorProducesNulls() {
        ForwardStats s = new ForwardStats.Acc().build();
        assertEquals(0, s.n());
        assertNull(s.meanPct());
        assertNull(s.medianPct());
        assertNull(s.excessPct());
    }

    @Test
    void computesMeanMedianPctPositiveAndMae() {
        ForwardStats.Acc a = new ForwardStats.Acc();
        a.add(10.0, -3.0, 4.0);
        a.add(-2.0, -6.0, 1.0);
        a.add(4.0, -1.0, 2.0);
        ForwardStats s = a.build();
        assertEquals(3, s.n());
        assertEquals(4.0, s.meanPct());            // (10-2+4)/3
        assertEquals(4.0, s.medianPct());          // sorted: -2,4,10
        assertEquals(66.67, s.pctPositive(), 0.01);
        assertEquals(-10.0 / 3.0, s.meanMaePct(), 0.01);
        assertEquals(-6.0, s.worstMaePct());
        assertEquals(7.0 / 3.0, s.meanBenchPct(), 0.01);
        assertEquals(s.meanPct() - s.meanBenchPct(), s.excessPct(), 0.01);
    }

    @Test
    void evenCountMedianAveragesMiddlePair() {
        ForwardStats.Acc a = new ForwardStats.Acc();
        a.add(1, -1, null); a.add(2, -1, null); a.add(3, -1, null); a.add(4, -1, null);
        assertEquals(2.5, a.build().medianPct());
    }
}
