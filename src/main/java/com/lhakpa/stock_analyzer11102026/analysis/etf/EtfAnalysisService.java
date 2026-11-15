package com.lhakpa.stock_analyzer11102026.analysis.etf;

import com.lhakpa.stock_analyzer11102026.analysis.candle.MarketStructure;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.universe.SymbolMaster;
import com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * ETF-specific research. Funds have no EPS, debt or CAN SLIM — this evaluates what a fund's data
 * actually supports: price trend, relative strength vs the benchmark, liquidity, 52-week position,
 * and name-derived fund characteristics. Metadata we cannot source (expense ratio, AUM, holdings)
 * is reported as unavailable, never fabricated.
 */
public class EtfAnalysisService {

    public record EtfReport(String ticker, String fundName, String assetType, LocalDate asOf,
                            Double lastClose, String trend, String structure,
                            double sma20, double sma50, double sma200,
                            Double return1M, Double return3M, Double return6M,
                            Double relStrengthVsBenchmark3M, String benchmark,
                            double avgDollarVolume50, double relativeVolume,
                            Double pctBelow52wHigh, Double pctAbove52wLow,
                            boolean leveragedSuspect, boolean inverseSuspect,
                            String classification, List<String> reasons,
                            List<String> unavailableMetadata, List<String> warnings) { }

    private final PriceBarStore bars;
    private final SymbolMasterStore master;
    private final Clock clock;
    private final String benchmarkSymbol;

    public EtfAnalysisService(PriceBarStore bars, SymbolMasterStore master, Clock clock,
                              String benchmarkSymbol) {
        this.bars = bars;
        this.master = master;
        this.clock = clock;
        this.benchmarkSymbol = benchmarkSymbol;
    }

    public Optional<EtfReport> analyze(String raw) {
        String ticker = raw.toUpperCase(Locale.ROOT);
        List<PriceBar> b = bars.load(ticker, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        if (b.size() < 60) {
            return Optional.empty();
        }
        List<String> reasons = new ArrayList<>();
        List<String> unavailable = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        SymbolMaster meta = master.find(ticker).orElse(null);
        String name = meta != null ? meta.name() : ticker;
        String assetType = meta != null ? meta.assetType().name() : "ETF"; // endpoint is ETF-scoped
        if (meta == null) {
            warnings.add("not present in symbol master — classification assumed from endpoint usage");
        }

        double last = b.get(b.size() - 1).close();
        double sma20 = MarketStructure.sma(b, 20);
        double sma50 = MarketStructure.sma(b, 50);
        double sma200 = MarketStructure.sma(b, 200);
        MarketStructure.Structure st = MarketStructure.structure(b, 3);

        String trend;
        if (sma20 > sma50 && sma50 > sma200 && last > sma20 && sma200 > 0) {
            trend = "UP";
            reasons.add("price above rising SMA20>50>200 stack");
        } else if (sma20 < sma50 && sma50 < sma200 && last < sma20 && sma200 > 0) {
            trend = "DOWN";
            reasons.add("price below falling SMA20<50<200 stack");
        } else {
            trend = "MIXED";
            reasons.add("moving averages not cleanly aligned");
        }

        Double r1m = ret(b, 21), r3m = ret(b, 63), r6m = ret(b, 126);
        Double rs = null;
        List<PriceBar> bench = bars.load(benchmarkSymbol, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
        if (!ticker.equals(benchmarkSymbol) && bench.size() > 63 && r3m != null) {
            Double benchR3m = ret(bench, 63);
            rs = r3m - benchR3m;
            reasons.add(String.format(Locale.ROOT, "3M relative strength vs %s: %+.1f%%",
                    benchmarkSymbol, rs * 100));
        } else if (ticker.equals(benchmarkSymbol)) {
            reasons.add("this IS the benchmark instrument");
        }

        double avgDollarVol = 0;
        int n = Math.min(50, b.size() - 1);
        for (int i = b.size() - 1 - n; i < b.size() - 1; i++) {
            avgDollarVol += b.get(i).close() * b.get(i).volume();
        }
        avgDollarVol /= Math.max(1, n);
        double avgVol = com.lhakpa.stock_analyzer11102026.analysis.candle.CandleMetrics
                .avgVolume(b, b.size() - 1, 14);
        double relVol = avgVol > 0 ? b.get(b.size() - 1).volume() / avgVol : 0;

        double hi52 = b.stream().skip(Math.max(0, b.size() - 252)).mapToDouble(PriceBar::high).max().orElse(last);
        double lo52 = b.stream().skip(Math.max(0, b.size() - 252)).mapToDouble(PriceBar::low).min().orElse(last);
        Double belowHi = hi52 > 0 ? (hi52 - last) / hi52 : null;
        Double aboveLo = lo52 > 0 ? (last - lo52) / lo52 : null;

        String upper = name.toUpperCase(Locale.ROOT);
        boolean leveraged = upper.matches(".*\\b(2X|3X|ULTRA|ULTRAPRO|LEVERAGED)\\b.*");
        boolean inverse = upper.matches(".*\\b(SHORT|INVERSE|BEAR)\\b.*");
        if (leveraged) {
            warnings.add("name indicates leveraged exposure — daily-reset path risk");
        }
        if (inverse) {
            warnings.add("name indicates inverse exposure — designed to move opposite the index");
        }

        unavailable.addAll(List.of("expense ratio", "fund AUM", "holdings/sector concentration",
                "tracking index methodology", "distribution yield"));
        warnings.add("fund metadata unavailable from configured providers (Alpaca/NASDAQ Trader/SEC) — "
                + "expense ratio, AUM and holdings are not estimated");

        String classification = "UP".equals(trend) && (rs == null || rs >= 0)
                ? "TREND_FAVORABLE" : "DOWN".equals(trend) ? "TREND_UNFAVORABLE" : "TREND_NEUTRAL";
        if (avgDollarVol < 1_000_000) {
            warnings.add(String.format(Locale.ROOT, "thin liquidity: avg dollar volume ~%.0f", avgDollarVol));
            reasons.add("liquidity below institutional-research minimum");
        }

        return Optional.of(new EtfReport(ticker, name, assetType, b.get(b.size() - 1).date(), last,
                trend, st.summary(), sma20, sma50, sma200, r1m, r3m, r6m, rs,
                ticker.equals(benchmarkSymbol) ? null : benchmarkSymbol, avgDollarVol, relVol,
                belowHi, aboveLo, leveraged, inverse, classification,
                List.copyOf(reasons), unavailable, List.copyOf(warnings)));
    }

    /** N-trading-day simple return ending at the last bar; null when history is short. */
    private static Double ret(List<PriceBar> b, int days) {
        if (b.size() <= days) {
            return null;
        }
        double prev = b.get(b.size() - 1 - days).close();
        return prev > 0 ? (b.get(b.size() - 1).close() - prev) / prev : null;
    }
}
