package com.lhakpa.stock_analyzer11102026.analysis.candle;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Context-aware candlestick interpretation over stored bars. A pattern is never a verdict: each
 * finding carries trend context, support/resistance proximity, volume confirmation, an invalidation
 * condition and a plain-language explanation. The last stored bar dated "today" is treated as
 * still-forming — patterns are anchored on fully completed candles only.
 */
public class CandleAnalysisService {

    /** Pattern instances older than this many bars are reported as history, not fresh findings. */
    public static final int FRESH_BARS = 5;

    public record InterpretedPattern(String date, String name, String direction, double strength,
                                     boolean fresh, boolean confirmed, String trendContext,
                                     String srContext, String volumeContext, double quality,
                                     String invalidation, String explanation) { }

    public record CandleReport(String symbol, LocalDate asOf, boolean lastBarComplete,
                               String trend, String structureSummary,
                               List<MarketStructure.Level> levels,
                               MarketStructure.Breakout breakout,
                               MarketStructure.Pullback pullback,
                               List<InterpretedPattern> patterns) { }

    private final PriceBarStore store;
    private final Clock clock;

    public CandleAnalysisService(PriceBarStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public Optional<CandleReport> analyze(String symbol) {
        List<PriceBar> bars = store.load(symbol.toUpperCase(Locale.ROOT),
                LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        if (bars.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(analyzeBars(symbol, bars, clock));
    }

    /**
     * Same pipeline as {@link #analyze(String)} but over an in-memory bar list — for callers
     * (e.g. directional bias) that already hold bars and should not re-query the store.
     */
    public static CandleReport analyzeBars(String symbol, List<PriceBar> bars, Clock clock) {
        LocalDate today = LocalDate.now(clock);
        boolean lastComplete = bars.get(bars.size() - 1).date().isBefore(today);
        // completed-only slice for confirmation-dependent logic
        List<PriceBar> done = lastComplete ? bars : bars.subList(0, bars.size() - 1);
        if (done.size() < 20) {
            return new CandleReport(symbol, bars.get(bars.size() - 1).date(), lastComplete,
                    MarketStructure.Trend.UNDEFINED.name(), "insufficient completed bars (" + done.size() + ")",
                    List.of(), null, null, List.of());
        }

        MarketStructure.Structure st = MarketStructure.structure(done, 3);
        // S/R zones within ±25% of last close — far-field history is noise for near-term reading
        double ref = done.get(done.size() - 1).close();
        List<MarketStructure.Level> levels = MarketStructure.levels(done, 3, 0.015, 12).stream()
                .filter(l -> Math.abs(l.price() - ref) / ref <= 0.25).toList();
        MarketStructure.Breakout breakout = MarketStructure.breakout(done, levels, 0.3, 1.2);
        MarketStructure.Pullback pullback = MarketStructure.pullback(done, st.trend(),
                MarketStructure.sma(done, 20), MarketStructure.sma(done, 50), levels, 0.02);

        List<InterpretedPattern> interpreted = new ArrayList<>();
        int lastIdx = done.size() - 1;
        int from = Math.max(0, lastIdx - 60); // keep report bounded: last ~3 months of patterns
        for (int i = from; i <= lastIdx; i++) {
            for (var p : CandlePatterns.at(done, i)) {
                interpreted.add(interpret(done, i, p, st.trend(), levels, clock));
            }
        }
        return new CandleReport(symbol, done.get(lastIdx).date(), lastComplete,
                st.trend().name(), st.summary(), levels, breakout, pullback, interpreted);
    }

    /** Context wraps one detected pattern: trend, S/R, volume, invalidation, explanation, quality. */
    private static InterpretedPattern interpret(List<PriceBar> bars, int i, CandlePatterns.PatternMatch p,
                                         MarketStructure.Trend trend, List<MarketStructure.Level> levels,
                                         Clock clock) {
        PriceBar bar = bars.get(i);
        boolean fresh = i >= bars.size() - 1 - FRESH_BARS;

        // trend context: does the pattern's direction agree with structure?
        String trendCtx;
        boolean aligned;
        if (trend == MarketStructure.Trend.UPTREND) {
            aligned = p.direction() == CandlePatterns.PatternMatch.Direction.BULLISH;
            trendCtx = "uptrend (higher highs & lows)" + (aligned ? " — pattern aligned" : " — counter-trend");
        } else if (trend == MarketStructure.Trend.DOWNTREND) {
            aligned = p.direction() == CandlePatterns.PatternMatch.Direction.BEARISH;
            trendCtx = "downtrend (lower highs & lows)" + (aligned ? " — pattern aligned" : " — counter-trend");
        } else if (trend == MarketStructure.Trend.SIDEWAYS) {
            aligned = false;
            trendCtx = "sideways structure — range patterns carry less weight";
        } else {
            aligned = false;
            trendCtx = "trend undefined (insufficient swings)";
        }

        // S/R context: nearest level within 3%
        String srCtx = "no nearby level";
        double srBonus = 0;
        for (MarketStructure.Level l : levels) {
            double dist = Math.abs(bar.close() - l.price()) / l.price();
            if (dist <= 0.03) {
                String kind = l.isResistance() ? "resistance" : "support";
                boolean meaningful = (l.isResistance() && p.direction() == CandlePatterns.PatternMatch.Direction.BEARISH)
                        || (!l.isResistance() && p.direction() == CandlePatterns.PatternMatch.Direction.BULLISH);
                srCtx = String.format(Locale.ROOT, "%s %.2f (%.1f%% away, %d touches)%s", kind, l.price(),
                        dist * 100, l.touches(), meaningful ? " — level-relevant" : "");
                if (meaningful) {
                    srBonus = 0.15;
                }
                break;
            }
        }

        // volume context: bar volume vs 14-bar average
        double avgVol = CandleMetrics.avgVolume(bars, i, CandlePatterns.BASELINE);
        double relVol = avgVol > 0 ? bar.volume() / avgVol : 0;
        boolean volConfirm = relVol >= 1.5;
        String volCtx = avgVol <= 0 ? "no volume baseline"
                : String.format(Locale.ROOT, "volume %.1f× average%s", relVol,
                        volConfirm ? " — confirming" : relVol < 0.8 ? " — below average" : "");

        // invalidation: level that negates the pattern's implication
        String invalidation = switch (p.direction()) {
            case BULLISH -> String.format(Locale.ROOT, "close below %.2f (pattern low)", bar.low());
            case BEARISH -> String.format(Locale.ROOT, "close above %.2f (pattern high)", bar.high());
            default -> "range expansion in either direction";
        };

        double quality = Math.min(1.0, p.strength() * 0.6 + (aligned ? 0.15 : 0)
                + srBonus + (volConfirm ? 0.1 : 0));

        String explanation = String.format(Locale.ROOT,
                "%s on %s (%s). Context: %s; %s; %s. This is evidence, not a prediction%s.",
                p.name().replace('_', ' '), bar.date(), p.measurements(), trendCtx, srCtx, volCtx,
                fresh ? "" : "; stale — formed " + (bars.size() - 1 - i) + " bars ago");

        boolean confirmed = bar.date().isBefore(LocalDate.now(clock));
        return new InterpretedPattern(bar.date().toString(), p.name(), p.direction().name(),
                Math.round(p.strength() * 100) / 100.0, fresh, confirmed, trendCtx, srCtx, volCtx,
                Math.round(quality * 100) / 100.0, invalidation, explanation);
    }
}
