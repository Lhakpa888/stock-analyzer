package com.lhakpa.stock_analyzer11102026.domain;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Provenance of a dataset.
 *
 * @param source      provider name, e.g. "SEC EDGAR companyfacts"
 * @param retrievedAt when the data was fetched by this application
 * @param asOf        latest date the data describes (last bar date, latest filing date, ...)
 * @param synthetic   true for demo fixture data that does not represent real market history
 * @param notes       free-text caveats
 */
public record DataSourceInfo(String source, Instant retrievedAt, LocalDate asOf, boolean synthetic, String notes) {

    public DataSourceInfo withAsOf(LocalDate newAsOf) {
        return new DataSourceInfo(source, retrievedAt, newAsOf, synthetic, notes);
    }
}
