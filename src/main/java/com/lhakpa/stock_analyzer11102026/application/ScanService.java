package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.analysis.market.MarketRegimeResult;
import com.lhakpa.stock_analyzer11102026.analysis.opportunity.OpportunityAssessment;
import com.lhakpa.stock_analyzer11102026.analysis.opportunity.OpportunityClassifier;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;
import com.lhakpa.stock_analyzer11102026.analysis.technical.TradeSetup;
import com.lhakpa.stock_analyzer11102026.config.ScanProperties;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.persistence.ScanCandidateEntity;
import com.lhakpa.stock_analyzer11102026.persistence.ScanCandidateRepository;
import com.lhakpa.stock_analyzer11102026.persistence.ScanRunEntity;
import com.lhakpa.stock_analyzer11102026.persistence.ScanRunRepository;
import com.lhakpa.stock_analyzer11102026.provider.UniverseProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Runs the daily opportunity scan: universe → per-ticker analysis → eligibility filters →
 * opportunity classification → ranked persistence. Per-ticker failures are counted and skipped;
 * they never abort the scan or fabricate results.
 */
public class ScanService {

    private static final Logger log = LoggerFactory.getLogger(ScanService.class);

    private final AnalysisService analysis;
    private final UniverseProvider universe;
    private final com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog catalog;
    private final ScanProperties scan;
    private final ScoringProperties scoring;
    private final ScanRunRepository runs;
    private final ScanCandidateRepository candidates;
    private final Clock clock;
    private final String dataMode;
    private final OpportunityClassifier classifier;
    private final com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore master;
    private final com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore bars;
    private final java.util.concurrent.atomic.AtomicBoolean scanning = new java.util.concurrent.atomic.AtomicBoolean();
    private final PickReportStore pickReports;
    private final tools.jackson.databind.json.JsonMapper json = tools.jackson.databind.json.JsonMapper.builder().build();

    public ScanService(AnalysisService analysis, UniverseProvider universe, ScanProperties scan,
                       ScoringProperties scoring, ScanRunRepository runs, ScanCandidateRepository candidates,
                       Clock clock, String dataMode) {
        this(analysis, universe, null, scan, scoring, runs, candidates, clock, dataMode);
    }

    public ScanService(AnalysisService analysis, UniverseProvider universe,
                       com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog catalog, ScanProperties scan,
                       ScoringProperties scoring, ScanRunRepository runs, ScanCandidateRepository candidates,
                       Clock clock, String dataMode) {
        this(analysis, universe, catalog, null, scan, scoring, runs, candidates, clock, dataMode);
    }

    public ScanService(AnalysisService analysis, UniverseProvider universe,
                       com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog catalog,
                       com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore master, ScanProperties scan,
                       ScoringProperties scoring, ScanRunRepository runs, ScanCandidateRepository candidates,
                       Clock clock, String dataMode) {
        this(analysis, universe, catalog, master, null, scan, scoring, runs, candidates, clock, dataMode);
    }

    public ScanService(AnalysisService analysis, UniverseProvider universe,
                       com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog catalog,
                       com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore master,
                       com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore bars, ScanProperties scan,
                       ScoringProperties scoring, ScanRunRepository runs, ScanCandidateRepository candidates,
                       Clock clock, String dataMode) {
        this(analysis, universe, catalog, master, bars, null, scan, scoring, runs, candidates, clock, dataMode);
    }

    public ScanService(AnalysisService analysis, UniverseProvider universe,
                       com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog catalog,
                       com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore master,
                       com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore bars, PickReportStore pickReports,
                       ScanProperties scan, ScoringProperties scoring, ScanRunRepository runs,
                       ScanCandidateRepository candidates, Clock clock, String dataMode) {
        this.pickReports = pickReports;
        this.master = master;
        this.bars = bars;
        this.analysis = analysis;
        this.universe = universe;
        this.catalog = catalog;
        this.scan = scan;
        this.scoring = scoring;
        this.runs = runs;
        this.candidates = candidates;
        this.clock = clock;
        this.dataMode = dataMode;
        this.classifier = new OpportunityClassifier(scoring);
    }

    /** Thrown when a scan is requested while another (manual or scheduled) holds the single scan slot. */
    public static class ScanInProgressException extends RuntimeException {
        public ScanInProgressException() {
            super("A scan is already running. Wait for it to finish before starting another.");
        }
    }

    /** Claims the single scan slot shared by manual and scheduled scans; throws if a scan already holds it. */
    public void claim() {
        if (!scanning.compareAndSet(false, true)) {
            throw new ScanInProgressException();
        }
    }

    /** Frees the slot taken by {@link #claim()} when the claimed scan will not run (e.g. it could not be queued). */
    public void release() {
        scanning.set(false);
    }

    public boolean isScanning() {
        return scanning.get();
    }

    /** Runs a scan in the slot already taken with {@link #claim()}, and always frees it afterwards. */
    public ScanRunEntity runClaimed(String trigger) {
        try {
            return runScan(trigger);
        } finally {
            release();
        }
    }

    /** Synchronous scan in the shared slot; throws {@link ScanInProgressException} if one is already running. */
    public ScanRunEntity scan(String trigger) {
        claim();
        return runClaimed(trigger);
    }

    /** Returns the completed (or failed) run entity. Callers hold the scan slot. */
    private ScanRunEntity runScan(String trigger) {
        Instant started = clock.instant();
        ScanRunEntity run = runs.save(new ScanRunEntity(trigger, dataMode, started));
        int analyzed = 0;
        int skipped = 0;
        List<ScanCandidateEntity> found = new ArrayList<>();
        java.util.Map<String, AnalysisService.Analysis> pickInputs = new java.util.HashMap<>();
        java.util.Map<String, Integer> dataGaps = new java.util.LinkedHashMap<>();
        String universeName = scan.getUniverse() == null || scan.getUniverse().isBlank()
                ? com.lhakpa.stock_analyzer11102026.universe.UniverseCatalog.ALPACA_LIQUID
                : scan.getUniverse().trim().toUpperCase(java.util.Locale.ROOT);
        try {
            boolean stored = catalog != null && catalog.isStored(universeName);
            List<String> tickers = stored ? catalog.symbols(universeName) : universe.tickers();
            run.setUniverse(universeName);
            if (scan.getUniverseMax() > 0 && tickers.size() > scan.getUniverseMax()) {
                // stored universes come back alphabetical; rank by stored liquidity before capping
                tickers = (stored ? byStoredDollarVolume(tickers) : tickers).subList(0, scan.getUniverseMax());
            }
            MarketRegimeResult regime = analysis.marketRegime();
            double minCanSlim = scan.getMinCanSlim() != null ? scan.getMinCanSlim() : scoring.getWatchlistCanSlim();

            for (String ticker : tickers) {
                try {
                    AnalysisService.Analysis detailed = analysis.analyzeWithInputs(ticker, Timeframe.DAILY);
                    AnalysisReport report = detailed.report();
                    analyzed++;
                    if (report.dataGap() != null) {
                        dataGaps.merge(report.dataGap().cause(), 1, Integer::sum);
                    }
                    Optional<OpportunityAssessment> a = classifier.classify(report);
                    if (a.isEmpty()) {
                        skipped++;
                        log.debug("scan ticker={} skipped: CAN SLIM {} below watchlist floor", ticker,
                                report.canSlim().total());
                        continue;
                    }
                    String reject = eligibilityReject(report, regime.regime().name(), minCanSlim);
                    if (reject != null) {
                        skipped++;
                        log.debug("scan ticker={} state={} excluded: {}", ticker, a.get().state(), reject);
                        continue;
                    }
                    found.add(toCandidate(run.getId(), report, a.get()));
                    pickInputs.put(report.ticker(), detailed);
                } catch (InsufficientDataException e) {
                    skipped++;
                    dataGaps.merge("no valid price history", 1, Integer::sum);
                    log.warn("scan ticker={} failed: {}", ticker, e.getMessage());
                } catch (com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException e) {
                    skipped++;
                    dataGaps.merge("no price data for the ticker", 1, Integer::sum);
                    log.warn("scan ticker={} failed: {}", ticker, e.getMessage());
                } catch (RuntimeException e) {
                    skipped++;
                    log.warn("scan ticker={} failed: {}", ticker, e.getMessage());
                }
            }

            found.sort(Comparator.comparingDouble(ScanCandidateEntity::getCanSlimScore).reversed()
                    .thenComparing(ScanCandidateEntity::getTicker));
            for (int i = 0; i < found.size(); i++) {
                found.set(i, withRank(found.get(i), i + 1));
            }
            candidates.saveAll(found);
            savePickReports(run.getId(), found, pickInputs);
            run.complete(tickers.size(), analyzed, found.size(), skipped, clock.instant());
            java.util.Map.Entry<String, Integer> top = dataGaps.entrySet().stream()
                    .max(java.util.Map.Entry.comparingByValue()).orElse(null); // ties: first seen wins
            run.dataGaps(dataGaps.values().stream().mapToInt(Integer::intValue).sum(),
                    top == null ? null : top.getKey(), top == null ? 0 : top.getValue());
            log.info("scan run={} trigger={} universe={} analyzed={} candidates={} skipped={}", run.getId(), trigger,
                    tickers.size(), analyzed, found.size(), skipped);
        } catch (RuntimeException e) {
            run.fail(e.getMessage(), clock.instant());
            runs.save(run);
            log.error("scan run={} failed: {}", run.getId(), e.getMessage(), e);
            throw e;
        }
        return runs.save(run);
    }

    /**
     * Newest completed run with its candidates, plus the newest run when it is still RUNNING or FAILED and
     * newer than that, so a scan in progress never empties the radar. Empty only when no scan has ever run.
     */
    public Optional<RadarResponse> latestRadar() {
        Optional<ScanRunEntity> newest = runs.findTopByOrderByStartedAtDesc();
        if (newest.isEmpty()) {
            return Optional.empty();
        }
        ScanRunEntity completed = runs.findTopByStatusOrderByStartedAtDesc(
                ScanRunEntity.Status.COMPLETED.name()).orElse(null);
        ScanRunEntity top = newest.get();
        ScanRunView latest = completed != null && top.getId().equals(completed.getId()) ? null : ScanRunView.from(top);
        List<CandidateView> found = completed == null ? List.of()
                : candidates.findByScanRunIdOrderByRankAsc(completed.getId()).stream().map(this::enrich).toList();
        return Optional.of(new RadarResponse(completed == null ? null : ScanRunView.from(completed),
                analysis.marketRegime(), found, latest));
    }

    /** Startup cleanup: a RUNNING row at boot belongs to a scan the previous process never finished. */
    public int failInterruptedRuns() {
        List<ScanRunEntity> stale = runs.findByStatus(ScanRunEntity.Status.RUNNING.name());
        if (stale.isEmpty()) {
            return 0;
        }
        Instant now = clock.instant();
        stale.forEach(r -> r.fail("Interrupted by restart", now));
        runs.saveAll(stale);
        log.warn("Marked {} interrupted scan run(s) FAILED on startup", stale.size());
        return stale.size();
    }

    public Optional<ScanRunView> run(Long id) {
        return runs.findById(id).map(ScanRunView::from);
    }

    public List<CandidateView> candidates(Long runId) {
        return candidates.findByScanRunIdOrderByRankAsc(runId).stream().map(this::enrich).toList();
    }

    /** Adds STOCK/ETF from the symbol master; null when the master hasn't been refreshed. */
    private CandidateView enrich(ScanCandidateEntity e) {
        String type = master == null ? null
                : master.find(e.getTicker()).map(m -> m.assetType().name()).orElse(null);
        return CandidateView.from(e, type);
    }

    /** The saved Pick Report JSON for one candidate, or empty for scans that ran before reports were saved. */
    public Optional<String> pickReport(Long runId, String ticker) {
        return pickReports == null ? Optional.empty()
                : pickReports.find(runId, ticker.trim().toUpperCase(java.util.Locale.ROOT));
    }

    /** Best effort: a snapshot that cannot be built or saved is logged and never fails the scan or its candidate. */
    private void savePickReports(Long runId, List<ScanCandidateEntity> saved,
                                 java.util.Map<String, AnalysisService.Analysis> inputs) {
        if (pickReports == null) {
            return;
        }
        java.time.LocalDate scanDate = java.time.LocalDate.now(clock);
        for (ScanCandidateEntity c : saved) {
            try {
                PickReportSnapshot snap = PickReportSnapshot.of(runId, scanDate, inputs.get(c.getTicker()));
                pickReports.save(runId, c.getTicker(), json.writeValueAsString(snap), clock.instant());
            } catch (RuntimeException e) {
                log.warn("scan run={} ticker={} pick report not saved: {}", runId, c.getTicker(), e.getMessage());
            }
        }
    }

    public List<ScanRunView> recentRuns() {
        return runs.findTop20ByOrderByStartedAtDesc().stream().map(ScanRunView::from).toList();
    }

    /**
     * Highest 50-bar average dollar volume first, from stored price history. Symbols without stored
     * bars go last in their original order (stable sort), so no stored data = unchanged order.
     */
    private List<String> byStoredDollarVolume(List<String> tickers) {
        if (bars == null) {
            return tickers;
        }
        java.util.Map<String, Double> adv = bars.avgDollarVolumes(50);
        List<String> ranked = new ArrayList<>(tickers);
        ranked.sort(Comparator.comparingDouble((String t) -> adv.getOrDefault(t, 0.0)).reversed());
        return ranked;
    }

    /** Returns null when eligible, otherwise the reason for exclusion. */
    private String eligibilityReject(AnalysisReport r, String regime, double minCanSlim) {
        Double price = r.technical().lastClose();
        if (price == null) {
            return "no last price";
        }
        if (!scan.priceInRange(price)) {
            return "price outside configured range";
        }
        Double adv = r.technical().avgDollarVolume50();
        if (adv == null || adv < scan.getMinAvgDollarVolume50()) {
            return "dollar liquidity below minimum";
        }
        if (r.canSlim().total() < minCanSlim) {
            return "CAN SLIM below minimum";
        }
        if (r.technicalScore().points() < scan.getMinTechnical()) {
            return "technical score below minimum";
        }
        if (!scan.getAllowedRegimes().isEmpty() && !scan.getAllowedRegimes().contains(regime)) {
            return "market regime not allowed";
        }
        return null;
    }

    private ScanCandidateEntity toCandidate(Long runId, AnalysisReport r, OpportunityAssessment a) {
        TradeSetup s = r.tradeSetup();
        Double bestRr = s.scenarios().stream().map(TradeSetup.RewardScenario::riskReward)
                .filter(java.util.Objects::nonNull).max(Double::compareTo).orElse(null);
        String reasons = String.join("\n", a.reasons());
        return new ScanCandidateEntity(runId, r.ticker(), r.companyName(), a.state().name(), 0, r.canSlim().total(),
                r.technicalScore().points(), r.institutionalConviction().points(), r.canSlim().completenessPct(),
                r.marketRegime().regime().name(), r.technical().lastClose(), r.asOf(), s.entry(), s.stop(), bestRr,
                s.pattern() == null ? null : s.pattern().name(), reasons, clock.instant());
    }

    /** Entities are immutable in practice; rebuild with rank since JPA merge on a fresh instance is simplest. */
    private ScanCandidateEntity withRank(ScanCandidateEntity e, int rank) {
        return new ScanCandidateEntity(e.getScanRunId(), e.getTicker(), e.getCompanyName(), e.getState(), rank,
                e.getCanSlimScore(), e.getTechnicalScore(), e.getInstitutionalScore(), e.getCompletenessPct(),
                e.getRegime(), e.getLastPrice(), e.getAsOfDate(), e.getEntryLevel(), e.getInvalidationLevel(),
                e.getBestRiskReward(), e.getSetupPattern(), e.getReasons(), e.getCreatedAt());
    }

    /**
     * {@code run} is the newest COMPLETED run (null before any has completed) and {@code candidates} are its
     * results. {@code latest} is the newest run when it is RUNNING or FAILED and newer than {@code run}, so the
     * screen can show progress or the error above the older results; null otherwise.
     */
    public record RadarResponse(ScanRunView run, MarketRegimeResult regime, List<CandidateView> candidates,
                                ScanRunView latest) {
    }
}
