package com.lhakpa.stock_analyzer11102026.analysis.validation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Evidence labels must (1) never claim "out of sample" when no OOS data exists and
 * (2) judge bearish patterns on direction-normalized outcomes (a fall = success).
 */
class PatternEvidenceLabelTest {

    private static final LocalDate START = LocalDate.of(2024, 1, 1);
    private static final String BULL = "BULLISH_ENGULFING";
    private static final String BEAR = "BEARISH_ENGULFING";

    /** 10 symbols × 6 events; 21d forward return ≈ fwd21 with noise, benchmark ≈ +0.5%. */
    private static PatternStudyService.Aggregator feed(LocalDate devCutoff, String pattern,
                                                       String dir, double fwd21) {
        var agg = new PatternStudyService.Aggregator(devCutoff);
        Random rng = new Random(11);
        for (int s = 0; s < 10; s++) {
            for (int e = 0; e < 6; e++) {
                double f = fwd21 + rng.nextGaussian() * 0.5;
                Double[] fwd = {f / 3, f / 2, f, f * 1.5};
                Double[] mae = {-0.5, -0.8, -1.0, -1.2};
                Double[] bench = {0.2, 0.3, 0.5, 0.8};
                agg.accept(new ValidationEvent("S" + s, START.plusDays(s * 30L + e), pattern, dir,
                        "r|v|s", Map.of("vs_sma200", "above"), fwd, mae, bench));
            }
        }
        return agg;
    }

    private static PatternStudyService.PatternResult only(PatternStudyService.Aggregator agg) {
        var rep = agg.build(10, 10, null, null, null, Map.of());
        assertEquals(1, rep.patterns().size());
        return rep.patterns().get(0);
    }

    @Test
    @DisplayName("strong edge without any OOS data is labeled in-sample only, never OOS")
    void noCutoff_strongEdge_isInSampleOnly() {
        var p = only(feed(null, BULL, "BULLISH", 3.0));
        assertEquals("PROMISING_IN_SAMPLE_ONLY", p.evidence());
    }

    @Test
    @DisplayName("strong edge with adequate OOS data keeps the OOS label")
    void cutoffBeforeAllEvents_strongEdge_isPromisingOos() {
        var p = only(feed(START.minusDays(1), BULL, "BULLISH", 3.0));
        assertEquals("PROMISING_OUT_OF_SAMPLE", p.evidence());
    }

    @Test
    @DisplayName("bearish pattern followed by falling prices is promising, not underperforming")
    void bearishPatternThatWorks_isPromising() {
        var p = only(feed(START.minusDays(1), BEAR, "BEARISH", -3.0));
        assertEquals("PROMISING_OUT_OF_SAMPLE", p.evidence());
    }

    @Test
    @DisplayName("bearish pattern followed by rising prices underperformed")
    void bearishPatternThatFails_underperformed() {
        var p = only(feed(START.minusDays(1), BEAR, "BEARISH", 3.0));
        assertEquals("UNDERPERFORMED_BASELINE", p.evidence());
    }

    @Test
    @DisplayName("few clusters: a large naive n must not produce a significant q-value")
    void threeClusters_strongNaiveT_isNotPromising() {
        var agg = new PatternStudyService.Aggregator(START.minusDays(1));
        Random rng = new Random(5);
        double[] symbolMeans = {4.0, 3.0, 0.6};      // excess vs 0.5 bench: 3.5, 2.5, 0.1
        for (int s = 0; s < symbolMeans.length; s++) {
            for (int e = 0; e < 30; e++) {
                double f = symbolMeans[s] + rng.nextGaussian() * 0.05;
                agg.accept(new ValidationEvent("S" + s, START.plusDays(s * 40L + e), BULL, "BULLISH",
                        "r|v|s", Map.of(), new Double[]{f, f, f, f},
                        new Double[]{-1.0, -1.0, -1.0, -1.0}, new Double[]{0.5, 0.5, 0.5, 0.5}));
            }
        }
        var p = only(agg);
        assertTrue(p.qValue() > 0.10, "3 symbols ≈ 3 independent obs; q=" + p.qValue());
        assertEquals("INCONCLUSIVE", p.evidence());
    }

    @Test
    @DisplayName("dev events whose forward window crosses the cutoff are purged per horizon")
    void devWindowsCrossingCutoffArePurged() {
        LocalDate cut = LocalDate.of(2025, 1, 1);
        var agg = new PatternStudyService.Aggregator(cut);
        for (LocalDate d : List.of(cut.minusDays(200), cut.minusDays(20))) {
            agg.accept(new ValidationEvent("S", d, BULL, "BULLISH", "r|v|s", Map.of(),
                    new Double[]{1.0, 1.0, 1.0, 1.0}, new Double[]{-1.0, -1.0, -1.0, -1.0},
                    new Double[]{0.1, 0.1, 0.1, 0.1}));
        }
        var p = only(agg);
        assertEquals(2, p.dev().get("5").n());
        assertEquals(2, p.dev().get("10").n());
        assertEquals(1, p.dev().get("21").n(), "20-day-old event's 21d window reaches the cutoff");
        assertEquals(1, p.dev().get("63").n());
        assertEquals(2, p.windows().get("63").n(), "full-sample windows are not purged");
    }
}
