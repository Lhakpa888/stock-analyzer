package com.lhakpa.stock_analyzer11102026.application.scoreboard;

import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;

import java.time.Clock;
import java.time.LocalDate;

/** Scores past Radar picks on request from stored adjusted bars. No table: results are recalculated each time. */
public class ScoreboardService {

    /** Radar tickers from this many days back are added to each scheduled price download. */
    public static final int RECENT_PICK_DAYS = 90;
    private static final LocalDate FIRST = LocalDate.of(1900, 1, 1);
    private static final LocalDate LAST = LocalDate.of(9999, 1, 1);

    private final ScoreboardStore store;
    private final PriceBarStore bars;
    private final String benchmark;
    private final Clock clock;

    public ScoreboardService(ScoreboardStore store, PriceBarStore bars, String benchmark, Clock clock) {
        this.store = store;
        this.bars = bars;
        this.benchmark = benchmark;
        this.clock = clock;
    }

    public PickScoreboard.Report scoreboard() {
        return PickScoreboard.compute(store.picks(), t -> bars.load(t, FIRST, LAST), bars.load(benchmark, FIRST, LAST),
                benchmark);
    }

    /** Recent Radar tickers, so their prices keep coming even when they are outside the download list. */
    public java.util.List<String> recentTickers() {
        return store.recentTickers(LocalDate.now(clock).minusDays(RECENT_PICK_DAYS));
    }
}
