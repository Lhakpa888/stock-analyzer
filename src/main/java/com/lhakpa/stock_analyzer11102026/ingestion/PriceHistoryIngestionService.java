package com.lhakpa.stock_analyzer11102026.ingestion;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.provider.MarketDataProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Idempotent daily-bar ingestion into {@link PriceBarStore}.
 * <ul>
 *   <li>First run per symbol loads {@code lookbackYears} of history.</li>
 *   <li>Later runs re-fetch an {@code overlapDays} window. If any overlapping stored close differs from the
 *       provider's, the adjusted history changed (split/dividend) and the symbol is fully reloaded in one
 *       transaction, so stored series never mix adjustment bases. Otherwise only newer bars are appended.</li>
 *   <li>Only completed sessions are stored: before 16:15 New York time the current day is excluded.</li>
 *   <li>Invalid bars are counted and dropped, never stored or repaired. A failure leaves the checkpoint's last
 *       bar date untouched so the next run retries safely.</li>
 * </ul>
 * Market holidays need no calendar here: the provider simply returns no bar for them.
 */
public class PriceHistoryIngestionService {

    public enum Outcome { FULL_LOAD, INCREMENTAL, UP_TO_DATE, RELOADED_ADJUSTMENT_CHANGED, FAILED }

    public record SymbolResult(String symbol, Outcome outcome, int inserted, int rejected, String error) { }

    public record RunSummary(int requested, int succeeded, int failed, int barsInserted, int reloaded,
                             List<SymbolResult> results) { }

    private static final Logger log = LoggerFactory.getLogger(PriceHistoryIngestionService.class);
    private static final ZoneId NY = ZoneId.of("America/New_York");
    private static final LocalTime SESSION_SETTLED = LocalTime.of(16, 15);
    private static final double CLOSE_TOLERANCE = 1e-4;

    private final MarketDataProvider provider;
    private final PriceBarStore store;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int lookbackYears;
    private final int overlapDays;
    private final String feed;

    public PriceHistoryIngestionService(MarketDataProvider provider, PriceBarStore store, TransactionTemplate tx,
                                        Clock clock, int lookbackYears, int overlapDays, String feed) {
        this.provider = provider;
        this.store = store;
        this.tx = tx;
        this.clock = clock;
        this.lookbackYears = lookbackYears;
        this.overlapDays = overlapDays;
        this.feed = feed;
    }

    public RunSummary ingestAll(List<String> symbols) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        symbols.forEach(s -> unique.add(normalize(s)));
        List<SymbolResult> results = new ArrayList<>();
        for (String s : unique) {
            results.add(ingest(s));
        }
        int failed = (int) results.stream().filter(r -> r.outcome() == Outcome.FAILED).count();
        int inserted = results.stream().mapToInt(SymbolResult::inserted).sum();
        int reloaded = (int) results.stream().filter(r -> r.outcome() == Outcome.RELOADED_ADJUSTMENT_CHANGED).count();
        RunSummary summary = new RunSummary(unique.size(), unique.size() - failed, failed, inserted, reloaded, results);
        log.info("price ingestion requested={} succeeded={} failed={} inserted={} reloaded={}",
                summary.requested(), summary.succeeded(), failed, inserted, reloaded);
        return summary;
    }

    public SymbolResult ingest(String rawSymbol) {
        String symbol = normalize(rawSymbol);
        Instant now = clock.instant();
        LocalDate to = lastCompletedSession(now);
        try {
            Optional<PriceBarStore.Checkpoint> cp = store.checkpoint(symbol);
            if (cp.isEmpty() || cp.get().lastBarDate() == null) {
                return fullLoad(symbol, to, now, Outcome.FULL_LOAD);
            }
            return incremental(symbol, cp.get().lastBarDate(), to, now);
        } catch (RuntimeException e) {
            String msg = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("price ingestion failed symbol={} error={}", symbol, msg);
            store.recordFailure(symbol, now, msg);
            return new SymbolResult(symbol, Outcome.FAILED, 0, 0, msg);
        }
    }

    private SymbolResult fullLoad(String symbol, LocalDate to, Instant now, Outcome outcome) {
        List<PriceBar> fetched = fetch(symbol, to.minusYears(lookbackYears), to);
        List<PriceBar> valid = fetched.stream().filter(PriceBar::isValid).toList();
        if (valid.isEmpty()) {
            throw new IllegalStateException("provider returned no valid bars up to " + to);
        }
        tx.executeWithoutResult(s -> {
            store.deleteSymbol(symbol);
            store.insert(symbol, valid, provider.name(), feed, now);
            store.recordSuccess(symbol, valid.get(valid.size() - 1).date(), valid.size(), outcome.name(), now);
        });
        return new SymbolResult(symbol, outcome, valid.size(), fetched.size() - valid.size(), null);
    }

    private SymbolResult incremental(String symbol, LocalDate lastBarDate, LocalDate to, Instant now) {
        LocalDate from = lastBarDate.minusDays(overlapDays);
        List<PriceBar> fetched = fetch(symbol, from, to);
        Map<LocalDate, PriceBar> stored = new HashMap<>();
        store.load(symbol, from, lastBarDate).forEach(b -> stored.put(b.date(), b));
        for (PriceBar b : fetched) {
            PriceBar old = stored.get(b.date());
            if (old != null && Math.abs(old.close() - b.close()) > CLOSE_TOLERANCE * Math.abs(old.close())) {
                log.info("adjusted history changed symbol={} date={} stored={} provider={} -> full reload",
                        symbol, b.date(), old.close(), b.close());
                return fullLoad(symbol, to, now, Outcome.RELOADED_ADJUSTMENT_CHANGED);
            }
        }
        List<PriceBar> fresh = fetched.stream().filter(b -> b.date().isAfter(lastBarDate)).toList();
        List<PriceBar> valid = fresh.stream().filter(PriceBar::isValid).toList();
        Outcome outcome = valid.isEmpty() ? Outcome.UP_TO_DATE : Outcome.INCREMENTAL;
        LocalDate newLast = valid.isEmpty() ? lastBarDate : valid.get(valid.size() - 1).date();
        tx.executeWithoutResult(s -> {
            if (!valid.isEmpty()) {
                store.insert(symbol, valid, provider.name(), feed, now);
            }
            store.recordSuccess(symbol, newLast, store.count(symbol), outcome.name(), now);
        });
        return new SymbolResult(symbol, outcome, valid.size(), fresh.size() - valid.size(), null);
    }

    private List<PriceBar> fetch(String symbol, LocalDate from, LocalDate to) {
        return provider.dailyBars(symbol, from, to).bars().stream()
                .filter(b -> !b.date().isAfter(to))
                .toList();
    }

    /** Most recent weekday whose regular session has closed and settled, in New York time. */
    static LocalDate lastCompletedSession(Instant now) {
        ZonedDateTime ny = now.atZone(NY);
        LocalDate d = ny.toLocalTime().isBefore(SESSION_SETTLED) ? ny.toLocalDate().minusDays(1) : ny.toLocalDate();
        while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) {
            d = d.minusDays(1);
        }
        return d;
    }

    private static String normalize(String s) {
        return s.trim().toUpperCase(Locale.ROOT);
    }
}
