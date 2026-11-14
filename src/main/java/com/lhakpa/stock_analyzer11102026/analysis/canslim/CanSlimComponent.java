package com.lhakpa.stock_analyzer11102026.analysis.canslim;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;

public interface CanSlimComponent {

    ComponentScore score(CanSlimInput input);
}
