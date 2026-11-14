package com.lhakpa.stock_analyzer11102026.analysis.opportunity;

/** Deterministic radar states. See OpportunityClassifier for exact rules. */
public enum OpportunityState {
    /** Fundamentals, technicals and entry conditions all confirmed on completed daily data. */
    READY_FOR_REVIEW,
    /** Promising characteristics but the technical trigger has not confirmed yet. */
    APPROACHING_ENTRY,
    /** Worth monitoring; not at an attractive or sufficiently supported entry. */
    WATCHLIST,
    /** A previously viable thesis is broken: stop breached, earnings or leadership failed, setup rejected. */
    INVALIDATED,
    /** Required inputs are missing, stale or unreliable. */
    INSUFFICIENT_DATA
}
