package com.lhakpa.stock_analyzer11102026.analysis.scoring;

import java.util.List;

/**
 * Explainable result for one scoring component. Missing inputs always contribute zero points.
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
        int metricsAvailable) {

    public enum Status { PASS, PARTIAL, FAIL, INSUFFICIENT_DATA }

    public ComponentScore {
        evidence = List.copyOf(evidence);
        warnings = List.copyOf(warnings);
        missing = List.copyOf(missing);
    }
}
