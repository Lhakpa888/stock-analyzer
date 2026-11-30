package com.lhakpa.stock_analyzer11102026.analysis.validation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The strongest-pair ablation must consider every factor the scorer actually emits —
 * it previously looked factors up by hard-coded names that did not match
 * DirectionalBiasService ("Structure & setup", "Candle patterns"), so those two were
 * silently scored as zero.
 */
class BiasAblationFactorNamesTest {

    @Test
    @DisplayName("strongest pair is chosen from the scorer's real factor names")
    void strongestPairUsesEmittedFactorNames() {
        var agg = new BiasValidationService.Aggregator();
        Random rng = new Random(3);
        for (int i = 0; i < 400; i++) {
            int f = i % 50;                                   // latent signal 0..49
            double fwd21 = f * 0.2 + rng.nextGaussian() * 0.1;
            Map<String, int[]> factors = new LinkedHashMap<>();
            factors.put("Trend", new int[]{rng.nextInt(26), 25});
            factors.put("Momentum", new int[]{rng.nextInt(26), 25});
            factors.put("Structure & setup", new int[]{Math.round(f * 20f / 49), 20});
            factors.put("Candle patterns", new int[]{Math.round(f * 10f / 49), 10});
            factors.put("Volume", new int[]{rng.nextInt(11), 10});
            factors.put("Market regime", new int[]{rng.nextInt(11), 10});
            agg.accept(new ValidationSample("S" + (i % 8), LocalDate.of(2020, 1, 1).plusDays(i),
                    i, 50, i % 2 == 0, factors,
                    new Double[]{fwd21 / 3, fwd21, fwd21 * 2},
                    new Double[]{-1.0, -1.0, -1.0},
                    new Double[]{0.1, 0.3, 0.6}));
        }
        var rep = agg.build(8, null, null, "SPY", null, Map.of());
        boolean found = rep.calibration().stream().anyMatch(r ->
                r.model().startsWith("strongest_pair:")
                        && r.model().contains("Structure & setup")
                        && r.model().contains("Candle patterns"));
        assertTrue(found, "expected strongest pair of the two signal factors, got: "
                + rep.calibration().stream().map(BiasValidationService.AblationRow::model)
                        .distinct().toList());
    }
}
