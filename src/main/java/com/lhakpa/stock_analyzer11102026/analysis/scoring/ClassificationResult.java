package com.lhakpa.stock_analyzer11102026.analysis.scoring;

import java.util.List;

public record ClassificationResult(Classification classification, List<String> reasons, List<String> riskFlags) {

    public ClassificationResult {
        reasons = List.copyOf(reasons);
        riskFlags = List.copyOf(riskFlags);
    }
}
