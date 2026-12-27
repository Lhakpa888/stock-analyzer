package com.lhakpa.stock_analyzer11102026.watchlist;

import com.lhakpa.stock_analyzer11102026.analysis.opportunity.OpportunityAssessment;
import com.lhakpa.stock_analyzer11102026.analysis.opportunity.OpportunityClassifier;
import com.lhakpa.stock_analyzer11102026.analysis.technical.SetupPattern;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TechnicalSnapshot;
import com.lhakpa.stock_analyzer11102026.application.AnalysisReport;
import com.lhakpa.stock_analyzer11102026.application.AnalysisService;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * End-of-day watchlist checks. Each check observes every symbol through the same analysis the
 * Analyze tab uses and alerts on <b>transitions only</b>, compared with the previous check:
 * <ul>
 *   <li>STATE_CHANGE — the Radar classification differs from the last one seen;</li>
 *   <li>BREAKOUT — a confirmed breakout (close above pivot on above-average volume) that was not
 *       confirmed at the previous check;</li>
 *   <li>STOP_HIT — the daily low touched the stop saved when the symbol was added (once only). The stop is
 *       re-scaled when a split or dividend re-adjusts the price history.</li>
 * </ul>
 * Adding a symbol records its starting state, so adding never alerts. Alerts are unique per
 * symbol/type/trading day in the database, so repeated checks cannot duplicate them.
 */
public class WatchlistService {

    /** Radar state used when the stock is below the watchlist floor and therefore not classified. */
    public static final String BELOW_FLOOR = "BELOW_FLOOR";

    private static final Logger log = LoggerFactory.getLogger(WatchlistService.class);

    /**
     * What one end-of-day observation of a symbol shows. {@code recentCloses} are the same price source's closes
     * by date, used to spot a split or dividend re-adjustment since the last check; empty when unknown.
     */
    public record Observation(LocalDate asOf, double close, double low, String state, boolean breakout,
                              Double entry, Double stop, java.util.Map<LocalDate, Double> recentCloses) {

        public Observation(LocalDate asOf, double close, double low, String state, boolean breakout,
                           Double entry, Double stop) {
            this(asOf, close, low, state, breakout, entry, stop, java.util.Map.of());
        }
    }

    @FunctionalInterface
    public interface Observer {
        Observation observe(String symbol);
    }

    public record CheckSummary(int checked, int failed, int alerts) { }

    private final WatchlistStore store;
    private final Observer observer;
    private final Clock clock;

    public WatchlistService(WatchlistStore store, Observer observer, Clock clock) {
        this.store = store;
        this.observer = observer;
        this.clock = clock;
    }

    /** Observe through the live analysis pipeline; the daily low comes from stored bars when present. */
    public static Observer fromAnalysis(AnalysisService analysis, OpportunityClassifier classifier,
                                        PriceBarStore bars) {
        return symbol -> {
            AnalysisReport r = analysis.analyze(symbol, Timeframe.DAILY);
            TechnicalSnapshot t = r.technical();
            if (t.lastClose() == null) {
                throw new IllegalArgumentException("No price data for " + r.ticker());
            }
            LocalDate asOf = t.lastDate() != null ? t.lastDate() : r.asOf();
            double close = t.lastClose();
            List<PriceBar> day = bars.load(r.ticker(), asOf, asOf);
            double low = day.isEmpty() ? close : day.get(day.size() - 1).low();
            String state = classifier.classify(r).map(OpportunityAssessment::state).map(Enum::name)
                    .orElse(BELOW_FLOOR);
            Double entry = r.tradeSetup().entry() != null ? r.tradeSetup().entry() : t.pivot();
            // closes by date from the same price source as `close`, to spot a re-adjusted history
            java.util.Map<LocalDate, Double> closes = new java.util.HashMap<>();
            analysis.prices(r.ticker(), Timeframe.DAILY).bars().forEach(b -> closes.put(b.date(), b.close()));
            return new Observation(asOf, close, low, state, t.pattern() == SetupPattern.BREAKOUT_CONFIRMED,
                    entry, r.tradeSetup().stop(), closes);
        };
    }

    public synchronized WatchlistItem add(String rawSymbol) {
        String symbol = normalize(rawSymbol);
        if (symbol.isEmpty()) {
            throw new IllegalArgumentException("Symbol is required");
        }
        if (store.find(symbol).isPresent()) {
            throw new IllegalArgumentException(symbol + " is already on the watchlist");
        }
        Observation o = observer.observe(symbol); // invalid/unknown tickers fail here, before anything is saved
        Instant now = Instant.now(clock);
        WatchlistItem item = store.insert(symbol, o.stop(), now);
        store.recordCheck(item.id(), o.state(), o.breakout(), o.asOf(), o.close(), o.entry(), null, now);
        return store.find(symbol).orElseThrow();
    }

    public void remove(String rawSymbol) {
        String symbol = normalize(rawSymbol);
        if (!store.delete(symbol)) {
            throw new IllegalArgumentException(symbol + " is not on the watchlist");
        }
    }

    public List<WatchlistItem> list() {
        return store.list();
    }

    /** Check every symbol; a failing symbol is recorded on its row and never stops the others. */
    public synchronized CheckSummary check() {
        int checked = 0, failed = 0, alerts = 0;
        for (WatchlistItem item : store.list()) {
            try {
                alerts += checkOne(item, observer.observe(item.symbol()));
                checked++;
            } catch (RuntimeException e) {
                failed++;
                log.warn("watchlist check failed for {}: {}", item.symbol(), e.getMessage());
                store.recordError(item.id(), e.getClass().getSimpleName() + ": " + e.getMessage(),
                        Instant.now(clock));
            }
        }
        return new CheckSummary(checked, failed, alerts);
    }

    private int checkOne(WatchlistItem item, Observation o) {
        Instant now = Instant.now(clock);
        int created = 0;
        if (item.lastState() != null && !item.lastState().equals(o.state())) {
            created += alert(item, "STATE_CHANGE", o, String.format("Radar state changed: %s → %s",
                    item.lastState(), o.state()), now);
        }
        if (o.breakout() && !item.lastBreakout()) {
            created += alert(item, "BREAKOUT", o, o.entry() == null
                    ? String.format("Confirmed breakout: closed %.2f on above-average volume", o.close())
                    : String.format("Confirmed breakout: closed %.2f above entry %.2f on above-average volume",
                    o.close(), o.entry()), now);
        }
        Double stopLevel = adjustedStop(item, o);
        LocalDate stopHitOn = item.stopHitOn();
        if (stopHitOn == null && stopLevel != null && o.low() <= stopLevel) {
            created += alert(item, "STOP_HIT", o, String.format("Stop hit: daily low %.2f touched stop %.2f",
                    o.low(), stopLevel), now);
            stopHitOn = o.asOf();
        }
        store.recordCheck(item.id(), o.state(), o.breakout(), o.asOf(), o.close(), o.entry(), stopHitOn, now);
        return created;
    }

    /**
     * The saved stop in today's price terms. Stored and provider prices are split- and dividend-adjusted and get
     * re-adjusted as a whole; when the close on the last checked day no longer reads as the close saved then, the
     * stop is scaled by the same ratio and saved. Differences up to half a cent count as rounding.
     */
    private Double adjustedStop(WatchlistItem item, Observation o) {
        Double stop = item.stopLevel();
        if (stop == null || item.lastCheckedDate() == null || item.lastClose() == null || !(item.lastClose() > 0)) {
            return stop;
        }
        Double now = o.recentCloses().get(item.lastCheckedDate());
        if (now == null || Math.abs(now - item.lastClose()) <= 0.005) {
            return stop;
        }
        double scaled = stop * (now / item.lastClose());
        log.info("watchlist {}: history re-adjusted since {} (close {} → {}), stop {} → {}", item.symbol(),
                item.lastCheckedDate(), item.lastClose(), now, stop, scaled);
        store.updateStop(item.id(), scaled);
        return scaled;
    }

    private int alert(WatchlistItem item, String type, Observation o, String message, Instant now) {
        return store.addAlert(item.symbol(), type, o.asOf(), message, now) ? 1 : 0;
    }

    public List<WatchlistAlert> alerts(boolean unreadOnly) {
        return store.alerts(unreadOnly);
    }

    public void markRead(long id) {
        if (!store.markRead(id, Instant.now(clock))) {
            throw new IllegalArgumentException("Unknown alert " + id);
        }
    }

    public int markAllRead() {
        return store.markAllRead(Instant.now(clock));
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }
}
