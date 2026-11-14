package com.lhakpa.stock_analyzer11102026.analysis.opportunity;

import java.util.List;

public record OpportunityAssessment(OpportunityState state, List<String> reasons) {

    public OpportunityAssessment {
        reasons = List.copyOf(reasons);
    }
}
