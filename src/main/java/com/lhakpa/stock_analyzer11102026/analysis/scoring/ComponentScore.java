package com.lhakpa.stock_analyzer11102026.analysis.scoring;

import java.util.List;

/**
 * Explainable result for one scoring component. Missing inputs always contribute zero points.
 * {@code noSource} is the subset of {@code missing} that the app has no data source for at all, as opposed to
 * inputs whose source failed or had no figure today.
 */
public record ComponentScore(
        String key,
        String name,
        double points,
        double maxPoints,
        Status status,
        List<String> evidence,
        List<String> warnings,
        List<String> missing,
        int metricsExpected,
        int metricsAvailable,
        List<String> noSource) {

    public enum Status { PASS, PARTIAL, FAIL, INSUFFICIENT_DATA }

    public ComponentScore {
        evidence = List.copyOf(evidence);
        warnings = List.copyOf(warnings);
        missing = List.copyOf(missing);
        noSource = noSource == null ? List.of() : List.copyOf(noSource);
    }

    /** Without inputs the app has no source for. */
    public ComponentScore(String key, String name, double points, double maxPoints, Status status,
                          List<String> evidence, List<String> warnings, List<String> missing,
                          int metricsExpected, int metricsAvailable) {
        this(key, name, points, maxPoints, status, evidence, warnings, missing, metricsExpected, metricsAvailable,
                List.of());
    }
}
