package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeAnalyzer;
import com.lhakpa.stock_analyzer11102026.analysis.validation.BiasValidationService;
import com.lhakpa.stock_analyzer11102026.analysis.validation.DevOosSplit;
import com.lhakpa.stock_analyzer11102026.analysis.validation.PatternStudyService;
import com.lhakpa.stock_analyzer11102026.analysis.validation.RegimeHistory;
import com.lhakpa.stock_analyzer11102026.analysis.validation.UniverseResolver;
import com.lhakpa.stock_analyzer11102026.analysis.validation.ValidationJobService;
import com.lhakpa.stock_analyzer11102026.config.DataProperties;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
 * Historical-signal validation endpoints. Synchronous GETs serve small ad-hoc studies; the
 * {@code /jobs} endpoints run broad-universe research asynchronously with persisted progress,
 * resumability, and per-symbol failure isolation. Results describe what happened AFTER signals
 * in stored history — they are research statistics, not forecasts.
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
    private final UniverseResolver resolver;
    private final ValidationJobService jobService;

    public ValidationController(PatternStudyService patternStudy, BiasValidationService biasValidation,
                                PriceBarStore store, MarketRegimeAnalyzer regimeAnalyzer,
                                DataProperties data, UniverseResolver resolver,
                                ValidationJobService jobService) {
        this.patternStudy = patternStudy;
        this.biasValidation = biasValidation;
        this.store = store;
        this.regimeAnalyzer = regimeAnalyzer;
        this.data = data;
        this.resolver = resolver;
        this.jobService = jobService;
    }

    // ── synchronous studies (small ad-hoc symbol lists) ───────────────────────

    @GetMapping("/patterns")
    @Operation(summary = "Forward-return study of every detected candlestick pattern",
            description = "Synchronous — use POST /jobs for broad-universe runs")
    public PatternStudyService.StudyReport patterns(
            @RequestParam(required = false) List<String> symbols,
            @RequestParam(required = false) String universe,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) String benchmark,
            @RequestParam(required = false) LocalDate devCutoff,
            @RequestParam(required = false, defaultValue = "0") int limit) {
        var res = resolve(symbols, universe, limit, UniverseResolver.MIN_BARS_PATTERN, from, to);
        List<PriceBar> bench = benchBars(benchmark);
        LocalDate cutoff = devCutoff != null ? devCutoff
                : DevOosSplit.defaultCutoff(range(from), rangeTo(to), res.coverage());
        return patternStudy.study(res.eligible(), range(from), rangeTo(to), regimes(), bench,
                cutoff, res.coverage());
    }

    @GetMapping("/bias")
    @Operation(summary = "Point-in-time reconstruction of directional-bias scores vs forward returns",
            description = "Synchronous — use POST /jobs for broad-universe runs")
    public BiasValidationService.BiasReport bias(
            @RequestParam(required = false) List<String> symbols,
            @RequestParam(required = false) String universe,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false, defaultValue = "0") int limit,
            @RequestParam(required = false) String benchmark) {
        int lim = limit > 0 ? limit : DEFAULT_LIMIT; // bias reconstruction is heavier — cap default
        var res = resolve(symbols, universe, lim, UniverseResolver.MIN_BARS_BIAS, from, to);
        LocalDate oosFrom = DevOosSplit.defaultCutoff(range(from), rangeTo(to), res.coverage());
        return biasValidation.validate(res.eligible(), range(from), rangeTo(to), regimes(),
                benchSymbol(benchmark), res.coverage(), oosFrom);
    }

    @GetMapping("/coverage")
    @Operation(summary = "Data coverage for a named universe without running a study")
    public UniverseResolver.Resolution coverage(
            @RequestParam(defaultValue = "STORED") String universe,
            @RequestParam(required = false) List<String> symbols,
            @RequestParam(required = false, defaultValue = "124") int minBars,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        return resolver.resolve(universe, symbols, minBars, from, to);
    }

    // ── async research jobs (broad universes) ─────────────────────────────────

    @PostMapping("/jobs")
    @Operation(summary = "Launch an async validation job (PATTERNS|BIAS|BACKTEST) over a universe")
    public ValidationJobService.JobView launch(@RequestBody JobLaunch body) {
        ValidationJobService.Kind kind = body.kind() == null ? ValidationJobService.Kind.PATTERNS
                : ValidationJobService.Kind.valueOf(body.kind().trim().toUpperCase(Locale.ROOT));
        var req = new ValidationJobService.JobRequest(body.universe(), body.symbols(),
                body.from(), body.to(), body.benchmark(), body.devCutoff(), body.strategy(),
                body.costBps(), body.slippageBps(), body.sizing(), body.riskPct(), body.oosFrom(),
                body.ingest());
        return jobService.submit(kind, req);
    }

    public record JobLaunch(String kind, String universe, List<String> symbols,
                            LocalDate from, LocalDate to, String benchmark, LocalDate devCutoff,
                            String strategy, Double costBps, Double slippageBps,
                            String sizing, Double riskPct, LocalDate oosFrom, Boolean ingest) { }

    @GetMapping("/jobs")
    @Operation(summary = "Recent validation jobs, most recent first")
    public List<ValidationJobService.JobView> jobs() {
        return jobService.list();
    }

    @GetMapping("/jobs/{id}")
    @Operation(summary = "Job status + per-symbol progress counts")
    public ValidationJobService.JobView job(@PathVariable long id) {
        return jobService.view(id);
    }

    @GetMapping("/jobs/{id}/result")
    @Operation(summary = "Aggregated job result (404 while running)")
    public ResponseEntity<String> jobResult(@PathVariable long id) {
        String json = jobService.resultJson(id);
        return json == null
                ? ResponseEntity.status(404).body("{\"error\":\"no result yet — job still running or failed\"}")
                : ResponseEntity.ok().header("Content-Type", "application/json").body(json);
    }

    @PostMapping("/jobs/{id}/resume")
    @Operation(summary = "Resume an INTERRUPTED/FAILED job; completed symbols are not re-scanned")
    public ValidationJobService.JobView resume(@PathVariable long id) {
        return jobService.resume(id);
    }

    /** Unknown universes, missing jobs, and bad resume states surface as 4xx, not 500. */
    @org.springframework.web.bind.annotation.ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> conflict(IllegalStateException e) {
        return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private UniverseResolver.Resolution resolve(List<String> symbols, String universe, int limit,
                                                int minBars, LocalDate from, LocalDate to) {
        String name = universe != null && !universe.isBlank() ? universe
                : (symbols != null && !symbols.isEmpty() ? UniverseResolver.CUSTOM : UniverseResolver.STORED);
        var res = resolver.resolve(name, symbols, minBars, from, to);
        List<String> eligible = res.eligible();
        if (limit > 0 && eligible.size() > limit) {
            eligible = eligible.subList(0, limit);
        }
        return new UniverseResolver.Resolution(name, res.coverage(), eligible, res.exclusions());
    }

    private String benchSymbol(String benchmark) {
        return benchmark != null && !benchmark.isBlank() ? benchmark.toUpperCase(Locale.ROOT)
                : (data.getBenchmarks().isEmpty() ? null : data.getBenchmarks().get(0));
    }

    private List<PriceBar> benchBars(String benchmark) {
        String sym = benchSymbol(benchmark);
        return sym == null ? List.of()
                : store.load(sym, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 1, 1));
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
