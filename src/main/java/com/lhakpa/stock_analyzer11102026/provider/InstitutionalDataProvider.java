package com.lhakpa.stock_analyzer11102026.provider;

import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;

import java.util.Optional;

public interface InstitutionalDataProvider {

    /** Tracked-manager holdings for the ticker, or empty when no data source is available. */
    Optional<HoldingsSummary> holdings(String ticker);

    String name();

    /** False when the app has no source for this data at all (the live 13F placeholder). */
    default boolean configured() {
        return true;
    }
}
