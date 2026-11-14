package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;

import java.util.List;

/**
 * @param total           0–100 (sum of component points, normalized to 100 if weights do not sum to 100)
 * @param completenessPct share of expected CAN SLIM metrics that were available
 */
public record CanSlimResult(double total, List<ComponentScore> components, double completenessPct) {

    public CanSlimResult {
        components = List.copyOf(components);
    }
}
