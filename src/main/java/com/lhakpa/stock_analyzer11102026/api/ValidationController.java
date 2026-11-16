package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.validation.BiasValidationService;
import com.lhakpa.stock_analyzer11102026.analysis.validation.PatternStudyService;
import com.lhakpa.stock_analyzer11102026.analysis.validation.RegimeHistory;
import com.lhakpa.stock_analyzer11102026.config.DataProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Historical-signal validation endpoints. Results describe what happened AFTER signals in stored
 * history — they are research statistics, not forecasts.
 */
@RestController
@RequestMapping("/api/v1/validation")
@Tag(name = "Validation", description = "Historical evaluation of candlestick signals and directional-bias scores")
public class ValidationController {

    private static final int DEFAULT_LIMIT = 100;

    private final PatternStudyService patternStudy;
    private final BiasValidationService biasValidation;
    private final PriceBarStore store;
    private final MarketRegimeAnalyzer regimeAnalyzer;
    private final DataProperties data;

    public ValidationController(PatternStudyService patternStudy, BiasValidationService biasValidation,
                                PriceBarStore store, MarketRegimeAnalyzer regimeAnalyzer,
                                DataProperties data) {
        this.patternStudy = patternStudy;
        this.biasValidation = biasValidation;
        this.store = store;
        this.regimeAnalyzer = regimeAnalyzer;
        this.data = data;
    }

    @GetMapping("/patterns")
    @Operation(summary = "Forward-return study of every detected candlestick pattern")
    public PatternStudyService.StudyReport patterns(
            @RequestParam(required = false) List<String> symbols,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false, defaultValue = "0") int limit) {
        return patternStudy.study(resolveSymbols(symbols, limit), range(from), rangeTo(to), regimes());
    }

    @GetMapping("/bias")
    @Operation(summary = "Point-in-time reconstruction of directional-bias scores vs forward returns")
    public BiasValidationService.BiasReport bias(
            @RequestParam(required = false) List<String> symbols,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false, defaultValue = "0") int limit,
            @RequestParam(required = false) String benchmark) {
        int lim = limit > 0 ? limit : DEFAULT_LIMIT; // bias reconstruction is heavier — cap default
        String bench = benchmark != null && !benchmark.isBlank() ? benchmark.toUpperCase(Locale.ROOT)
                : (data.getBenchmarks().isEmpty() ? null : data.getBenchmarks().get(0));
        return biasValidation.validate(resolveSymbols(symbols, lim), range(from), rangeTo(to),
                regimes(), bench);
    }

    private List<String> resolveSymbols(List<String> requested, int limit) {
        Set<String> bench = data.getBenchmarks().stream()
                .map(b -> b.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        List<String> out = requested == null || requested.isEmpty()
                ? store.symbols().stream().filter(s -> !bench.contains(s)).toList()
                : requested.stream().map(s -> s.trim().toUpperCase(Locale.ROOT))
                        .filter(s -> !s.isEmpty()).toList();
        return limit > 0 && out.size() > limit ? out.subList(0, limit) : out;
    }

    private RegimeHistory regimes() {
        Map<String, List<PriceBar>> bench = new LinkedHashMap<>();
        for (String b : data.getBenchmarks()) {
            bench.put(b.toUpperCase(Locale.ROOT), store.load(b.toUpperCase(Locale.ROOT),
                    LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1)));
        }
        return new RegimeHistory(bench, regimeAnalyzer);
    }

    private static LocalDate range(LocalDate from) { return from != null ? from : LocalDate.of(1900, 1, 1); }

    private static LocalDate rangeTo(LocalDate to) { return to != null ? to : LocalDate.of(9999, 1, 1); }
}
