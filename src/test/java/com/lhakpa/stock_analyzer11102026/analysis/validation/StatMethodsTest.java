package com.lhakpa.stock_analyzer11102026.analysis.validation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StatMethodsTest {

    @Test
    void spearmanPerfectMonotone() {
        double[] x = {1, 2, 3, 4, 5};
        double[] y = {10, 20, 30, 40, 50};
        assertEquals(1.0, StatMethods.spearman(x, y), 1e-9);
        assertEquals(-1.0, StatMethods.spearman(x, new double[]{50, 40, 30, 20, 10}), 1e-9);
    }

    @Test
    void spearmanConstantInputIsNaN() {
        assertTrue(Double.isNaN(StatMethods.spearman(new double[]{2, 2, 2, 2},
                new double[]{1, 5, 3, 9})));
        assertTrue(Double.isNaN(StatMethods.spearman(new double[]{1, 2}, new double[]{1, 2})));
    }

    @Test
    void benjaminiHochbergOrdersQ() {
        // 3 hypotheses: strong, borderline, none — BH q-values are monotone after ranking
        double[] q = StatMethods.benjaminiHochberg(new double[]{0.001, 0.04, 0.60});
        assertTrue(q[0] < q[1], "smaller p must get smaller q");
        assertTrue(q[1] < q[2]);
        assertEquals(0.003, q[0], 1e-6);          // 0.001 * 3/1
        assertTrue(q[2] <= 1.0);
    }

    @Test
    void classifyBranches() {
        // insufficient
        assertEquals(StatMethods.Evidence.INSUFFICIENT_SAMPLE,
                StatMethods.classify(10, 2.0, 1.0, 3.0, 0.01));
        // promising: positive excess, CI above zero, q ok
        assertEquals(StatMethods.Evidence.PROMISING_OUT_OF_SAMPLE,
                StatMethods.classify(50, 2.0, 0.5, 3.5, 0.05));
        // high q kills promising
        assertEquals(StatMethods.Evidence.INCONCLUSIVE,
                StatMethods.classify(50, 2.0, 0.5, 3.5, 0.30));
        // underperformed: CI below zero
        assertEquals(StatMethods.Evidence.UNDERPERFORMED_BASELINE,
                StatMethods.classify(50, -2.0, -3.5, -0.5, 0.5));
        // no edge: CI straddles zero and excess is tiny
        assertEquals(StatMethods.Evidence.NO_DEMONSTRATED_EDGE,
                StatMethods.classify(50, 0.05, -1.0, 1.0, 0.5));
        // inconclusive: CI straddles zero but excess not tiny
        assertEquals(StatMethods.Evidence.INCONCLUSIVE,
                StatMethods.classify(50, 1.5, -0.5, 3.5, 0.05));
    }

    @Test
    void clusterBootstrapSeparatesGroups() {
        // two clusters of well-separated diffs → CI should sit above zero
        List<Double> diffs = new ArrayList<>();
        List<String> clusters = new ArrayList<>();
        // 6 clusters with distinct means (2.0..4.5) — resampling produces a real distribution
        String[] syms = {"A", "B", "C", "D", "E", "F"};
        for (int i = 0; i < 60; i++) {
            diffs.add(2.0 + (i % 6) * 0.5 + (i % 5) * 0.02);
            clusters.add(syms[i % 6]);
        }
        double[] ci = StatMethods.clusterBootstrapCi95(diffs, clusters, 500);
        assertFalse(Double.isNaN(ci[0]));
        assertTrue(ci[0] > 0, "CI lo should exceed 0 for clearly-positive diffs, got " + ci[0]);
        assertTrue(ci[1] >= ci[0]);
    }

    @Test
    void clusterBootstrapDegenerateInputs() {
        assertTrue(Double.isNaN(StatMethods.clusterBootstrapCi95(
                List.of(1.0), List.of("A"), 100)[0]));
        // single cluster → can't resample → NaN
        assertTrue(Double.isNaN(StatMethods.clusterBootstrapCi95(
                List.of(1.0, 2.0, 3.0), List.of("A", "A", "A"), 100)[0]));
    }

    @Test
    void pairedTDetectsShift() {
        List<Double> diffs = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            diffs.add(1.0 + i * 0.01); // clearly positive paired diffs
        }
        double t = StatMethods.pairedT(diffs);
        assertTrue(t > 2.0, "paired t for consistently positive diffs should exceed 2, got " + t);
        assertTrue(StatMethods.tPValue(t, 50) < 0.05);
    }

    @Test
    void tPValueUsesStudentTailsForSmallDf() {
        // t = 2.228 with df = 10 is the textbook two-sided 5% critical value
        assertEquals(0.05, StatMethods.tPValue(2.228, 11), 0.002);
        // df = 2, t = 4.303 → 5%
        assertEquals(0.05, StatMethods.tPValue(4.303, 3), 0.002);
    }

    @Test
    void clusterTPValueTreatsEachClusterAsOneObservation() {
        List<Double> vals = new ArrayList<>();
        List<String> clusters = new ArrayList<>();
        double[] centers = {1.0, -0.2, 0.8};
        java.util.Random rng = new java.util.Random(1);
        for (int c = 0; c < centers.length; c++) {
            for (int i = 0; i < 100; i++) {
                vals.add(centers[c] + rng.nextGaussian() * 0.01);
                clusters.add("C" + c);
            }
        }
        assertTrue(StatMethods.tPValue(StatMethods.pairedT(vals), vals.size()) < 1e-6,
                "naive test treats 300 correlated obs as independent");
        assertTrue(StatMethods.clusterTPValue(vals, clusters) > 0.10,
                "with 3 clusters the evidence is weak");
    }

    @Test
    void clusterTPValueSingleClusterIsUninformative() {
        assertEquals(1.0, StatMethods.clusterTPValue(List.of(1.0, 2.0, 3.0), List.of("A", "A", "A")));
    }
}
