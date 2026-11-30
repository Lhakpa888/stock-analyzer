package com.lhakpa.stock_analyzer11102026.analysis.validation;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Regression: Aggregator.build() crashed with ArrayIndexOutOfBounds (job 15, 506 symbols)
 *  because the cluster-count shortcut called Acc.build(0) -> bootstrap with reps=0 on an
 *  empty means array whenever >=2 clusters had paired benchmark diffs. */
class AggregatorMultiClusterTest {

    private static ValidationEvent ev(String sym, String pattern, String dir, int day) {
        Double[] fwd = {1.5, 2.0, 3.0, 4.0};
        Double[] mae = {-0.5, -0.8, -1.0, -1.2};
        Double[] bench = {0.5, 0.6, 0.8, 1.0};
        return new ValidationEvent(sym, LocalDate.of(2026, 1, day), pattern, dir,
                "r|v|s", Map.of("trend", "ABOVE"), fwd, mae, bench);
    }

    @Test
    void buildWithMultipleClustersAndBenchmarkPairsDoesNotThrow() {
        var agg = new PatternStudyService.Aggregator(null);
        for (int d = 1; d <= 10; d++) {
            for (String sym : new String[]{"AAA", "BBB", "CCC"}) {
                agg.accept(ev(sym, "BULLISH_ENGULFING", "BULLISH", d));
            }
        }
        var report = assertDoesNotThrow(() -> agg.build(3, 3, null, null, null, Map.of()));
        var pr = report.patterns().stream().filter(p -> "BULLISH_ENGULFING".equals(p.pattern()))
                .findFirst().orElseThrow();
        assertTrue(pr.clusters() >= 2, "cluster count should reflect all contributing symbols");
        assertTrue(pr.events() == 30);
    }
}
