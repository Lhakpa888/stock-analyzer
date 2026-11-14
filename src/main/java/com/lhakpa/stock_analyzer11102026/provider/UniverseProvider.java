package com.lhakpa.stock_analyzer11102026.provider;

import java.util.List;

/** Source of ticker symbols to scan. Implementations must not fabricate symbols. */
public interface UniverseProvider {

    /** Candidate tickers, already filtered to the configured maximum. Order is deterministic. */
    List<String> tickers();

    String name();
}
