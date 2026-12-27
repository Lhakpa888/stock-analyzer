package com.lhakpa.stock_analyzer11102026.paper;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Internal paper-trading ledger over stored daily bars. Entries fill at the latest stored close with an ATR-based
 * stop mirroring the trade-setup evaluator. {@link #refresh()} walks each open position through stored bars after
 * the entry date and applies the breakout-strategy exits (intra-bar stop, close below SMA50, 63-session cap), so a
 * stop that triggered days ago records its actual breach date. Nothing is routed to a broker. The ledger keeps entry
 * terms; stored bars are converted back through the split/dividend factor (see {@link PaperPosition}).
 */
public class PaperTradingService {

    private static final int MAX_HOLD = 63;
    private static final int EXIT_MA = 50;
    private static final int LOOKBACK_DAYS = 450;

    private final PaperPositionStore positions;
    private final PriceBarStore bars;
    private final ScoringProperties props;

    public PaperTradingService(PaperPositionStore positions, PriceBarStore bars, ScoringProperties props) {
        this.positions = positions;
        this.bars = bars;
        this.props = props;
    }

    public PaperPosition open(String symbol, double shares) {
        if (!(shares > 0) || Double.isInfinite(shares)) {
            throw new IllegalArgumentException("shares must be a number greater than 0, got " + shares);
        }
        String sym = symbol.trim().toUpperCase(Locale.ROOT);
        List<PriceBar> hist = bars.load(sym, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        if (hist.isEmpty()) {
            throw new IllegalArgumentException("No stored bars for " + sym + "; ingest it first");
        }
        if (hist.size() > LOOKBACK_DAYS) {
            hist = hist.subList(hist.size() - LOOKBACK_DAYS, hist.size());
        }
        PriceBar last = hist.get(hist.size() - 1);
        double atr = atr(hist);
        double atrStop = last.close() - props.getStopAtrMultiple() * atr;
        double pctStop = last.close() * (1 - props.getMaxLossPct() / 100.0);
        double stop = atr > 0 ? Math.max(atrStop, pctStop) : pctStop;
        return positions.open(sym, shares, last.date(), last.close(), stop, "MANUAL");
    }

    /**
     * Applies exit rules to every open position over stored bars after its entry date. Returns positions closed.
     * Stored bars may have been re-adjusted for a split or dividend since entry: the stop is compared in today's
     * stored terms ({@code stop × factor}) and exits are saved back in entry terms ({@code ÷ factor}). A position
     * without a stored bar on its exact entry date is left open (see {@link #list()} for the reason).
     */
    public synchronized int refresh() {
        int closed = 0;
        for (PaperPosition p : positions.listOpen()) {
            List<PriceBar> hist = bars.load(p.symbol(), p.entryDate().minusDays(LOOKBACK_DAYS),
                    LocalDate.of(9999, 1, 1));
            int entryIdx = exactIndex(hist, p.entryDate());
            if (entryIdx < 0) {
                continue;
            }
            double factor = hist.get(entryIdx).close() / p.entryPrice();
            double stop = p.stopPrice() * factor;
            for (int i = entryIdx + 1; i < hist.size(); i++) {
                PriceBar b = hist.get(i);
                if (b.low() <= stop) {
                    if (positions.close(p.id(), b.date(), Math.min(stop, b.open()) / factor, "STOP")) {
                        closed++;
                    }
                    break;
                }
                int age = i - entryIdx;
                boolean timeout = age >= MAX_HOLD;
                boolean smaBreak = b.close() < sma(hist, i, EXIT_MA);
                if (timeout || smaBreak) {
                    boolean hasNext = i + 1 < hist.size();
                    if (positions.close(p.id(), hasNext ? hist.get(i + 1).date() : b.date(),
                            (hasNext ? hist.get(i + 1).open() : b.close()) / factor,
                            timeout ? "MAX_HOLD" : "SMA50_EXIT")) {
                        closed++;
                    }
                    break;
                }
            }
        }
        return closed;
    }

    /** Manual close at the latest stored close. Runs one at a time with {@link #refresh()}; never closes twice. */
    public synchronized PaperPosition close(long id) {
        PaperPosition p = positions.find(id)
                .orElseThrow(() -> new IllegalArgumentException("Unknown position " + id));
        if (!"OPEN".equals(p.status())) {
            return p;
        }
        Double factor = adjustment(p);
        if (factor == null) {
            throw new IllegalArgumentException(missingEntryBar(p) + "; cannot close it at a real price");
        }
        LocalDate latest = bars.latestTradeDate().orElse(LocalDate.now());
        List<PriceBar> hist = bars.load(p.symbol(), latest.minusDays(10), latest);
        if (hist.isEmpty()) {
            throw new IllegalArgumentException(p.symbol() + " has no stored price in the 10 days up to " + latest
                    + "; ingest recent prices before closing, so the exit is a real price");
        }
        PriceBar last = hist.get(hist.size() - 1);
        positions.close(id, last.date(), last.close() / factor, "MANUAL"); // no-op if an exit already applied
        return positions.find(id).map(PaperPosition::withRealized).orElse(p);
    }

    public List<PaperPosition> list() {
        List<PaperPosition> out = new ArrayList<>();
        for (PaperPosition p : positions.list()) {
            if ("OPEN".equals(p.status())) {
                Double factor = adjustment(p);
                if (factor == null) {
                    out.add(p.withProblem(missingEntryBar(p)));
                    continue;
                }
                LocalDate latest = bars.latestTradeDate().orElse(null);
                Double mark = null;
                if (latest != null) {
                    List<PriceBar> h = bars.load(p.symbol(), latest.minusDays(10), latest);
                    mark = h.isEmpty() ? null : h.get(h.size() - 1).close() / factor;
                }
                out.add(p.withMark(mark));
            } else {
                out.add(p.withRealized());
            }
        }
        return out;
    }

    /** Stored close on the entry date ÷ entry price (1.0 until a re-adjustment); null with no bar on that date. */
    private Double adjustment(PaperPosition p) {
        List<PriceBar> day = bars.load(p.symbol(), p.entryDate(), p.entryDate());
        return day.isEmpty() || !(p.entryPrice() > 0) ? null : day.get(0).close() / p.entryPrice();
    }

    private static String missingEntryBar(PaperPosition p) {
        return "No stored bar on the entry date " + p.entryDate() + " for " + p.symbol()
                + ", so prices can't be adjusted for splits or dividends since entry";
    }

    private static int exactIndex(List<PriceBar> hist, LocalDate date) {
        for (int i = hist.size() - 1; i >= 0; i--) {
            if (hist.get(i).date().equals(date)) {
                return i;
            }
        }
        return -1;
    }


    private static double sma(List<PriceBar> h, int endExclusive, int window) {
        int from = Math.max(0, endExclusive - window + 1);
        double s = 0;
        for (int i = from; i <= endExclusive; i++) {
            s += h.get(i).close();
        }
        return s / (endExclusive - from + 1);
    }

    /** Wilder ATR(14) on true range; uses all available TRs when fewer than 14. */
    private static double atr(List<PriceBar> h) {
        int n = h.size();
        if (n < 2) {
            return 0;
        }
        double[] tr = new double[n - 1];
        for (int i = 1; i < n; i++) {
            PriceBar b = h.get(i);
            PriceBar p = h.get(i - 1);
            tr[i - 1] = Math.max(b.high() - b.low(),
                    Math.max(Math.abs(b.high() - p.close()), Math.abs(b.low() - p.close())));
        }
        int seed = Math.min(14, tr.length);
        double atr = 0;
        for (int i = 0; i < seed; i++) {
            atr += tr[i];
        }
        atr /= seed;
        for (int i = seed; i < tr.length; i++) {
            atr = (atr * 13 + tr[i]) / 14;
        }
        return atr;
    }
}
