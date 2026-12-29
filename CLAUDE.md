# CLAUDE.md — Stock Research App

Guidance for Claude when working in this repo. Read this before making changes.

## How to work here

These follow the Karpathy guidelines, made specific to this repo. Where they
conflict with generic global rules, these win for this project.

1. **Think before coding.** State your assumptions before you edit. In this repo
   the usual ambiguities are: DEMO vs LIVE data, which validation job kind
   (PATTERNS/BIAS/BACKTEST), and whether "the DB" means the live `stockradar`
   Postgres or test H2. If a request could mean two things, ask. Don't pick
   one silently. Check the "Non-bugs" list below before you "fix" something
   that looks wrong.
2. **Simplicity first.** Write the smallest change that solves the request.
   Don't add new SPIs, config flags, strategies, or abstractions unless asked.
   Prefer extending an existing class (`PriceBarStore`, `ValidationJobStore`,
   `Indicators`) over creating a parallel one. Don't add error handling for
   states that can't happen. Provider failures already go through
   `ResilientExecutor` and `GlobalExceptionHandler`.
3. **Surgical changes.** Touch only the lines the task needs. Don't reformat, re-order imports, or
   "modernize" nearby code, and don't edit applied Flyway migrations. Clean up
   only the orphans your own change creates. If you notice unrelated problems,
   mention them and leave them alone.
4. **Goal-driven execution.** Turn each task into a check you can verify. For
   a bug, write a failing test that reproduces it, then make it pass. For a
   refactor, the same tests must pass before and after. For multi-step work,
   write a short plan with a `→ verify:` step for each item. A task is done
   only when the **Definition of done** below passes.

## What this app is

A stock-research tool: it screens a tradable universe, scores each ticker
(CAN SLIM, technical, institutional conviction, market regime, directional bias),
detects candle patterns + market structure, backtests entry strategies, runs
simulated paper trading, ingests price history, and performs large-scale
historical *validation studies* (pattern forward-return statistics, bias-score
calibration, strategy backtest rollups) as resumable async jobs.

## Stack

- **Backend**: Java 21 LTS (Gradle toolchain `JavaLanguageVersion.of(21)`; bytecode major 65 — run
  `./gradlew clean` after switching JDKs, since class files from a newer JDK will not run on 21),
  Spring Boot 4.1.2, `JdbcTemplate` (no JPA entities for hot paths; a few JPA
  repositories for scan persistence), Flyway, Caffeine cache.
- **DB**: PostgreSQL `jdbc:postgresql://localhost:5432/stockradar` (live),
  H2 in-memory `MODE=PostgreSQL` (tests only — see Test isolation below).
- **Frontend**: React 19 + TypeScript, Vite (`/api` → `localhost:8080` proxy),
  vitest + Testing Library, Playwright for e2e.
- **Ports**: frontend `5173`, backend `8080`.

## Layout

```
src/main/java/com/lhakpa/stock_analyzer11102026/
├── api/            REST controllers (all under /api/v1) + GlobalExceptionHandler
├── application/    AnalysisService, ScanService, ScanScheduler, report/view DTOs
├── analysis/
│   ├── canslim/    C-A-N-S-L-I-M component scorers → CanSlimResult
│   ├── technical/  Indicators (SMA/EMA/RSI/MACD/ATR), TechnicalAnalyzer,
│   │               TradeSetupEvaluator (entry/stop/R:R scenarios)
│   ├── candle/     CandlePatterns, CandleMetrics, MarketStructure (S/R levels, breakouts)
│   ├── market/     MarketRegimeAnalyzer (index SMA50/200, distribution days),
│   │               MarketBreadth
│   ├── backtest/   BacktestEngine + strategies {buyhold, breakout,
│   │               momentum_breakout, pullback_entry}, equity curve (CAGR/Sharpe/dd)
│   ├── forecast/   DirectionalBiasService (weighted multi-factor score, ~20d ATR band)
│   ├── scoring/    ResearchClassifier, ComponentScore
│   ├── validation/ ★ async job system — see "Validation jobs" below
│   ├── health/, institutional/, opportunity/, etf/
├── ingestion/      PriceBarStore (thin JdbcTemplate wrapper), IngestionRunner,
│                   PriceHistoryIngestionService (checkpointed batched loads)
├── provider/       MarketDataProvider / FundamentalsProvider / UniverseProvider /
│                   InstitutionalDataProvider SPIs
│   ├── alpaca/     AlpacaMarketDataProvider + AlpacaUniverseProvider
│   ├── sec/        SecEdgarFundamentalsProvider (XBRL companyfacts)
│   ├── demo/       deterministic synthetic providers (DATA_MODE=DEMO default)
│   └── support/    ResilientExecutor (retry/backoff), DataQualityValidator
├── universe/       SymbolMaster, UniverseCatalog, NasdaqTradedParser,
│                   WikipediaConstituentsParser, UniverseRefreshService
├── paper/          PaperTradingService + PaperPositionStore (sim only — never live orders)
├── trading/        Orders at Alpaca, placed only by the user's click — see "Trading" below
├── watchlist/      WatchlistService + WatchlistStore (end-of-day checks, transition-only alerts)
├── thirteenf/      SEC 13F holdings: ThirteenFLoader (EDGAR filings, OpenFIGI CUSIP→ticker), ThirteenFStore,
│                   SecThirteenFProvider (InstitutionalDataProvider), ThirteenFRunner (background + weekly load)
├── persistence/    JPA entities/repos for analysis_run, scan_run, scan_candidate
└── domain/         PriceBar, PriceSeries, FundamentalsSnapshot, Timeframe, enums

src/main/resources/db/migration/   V1 analysis_run · V2 scan tables · V3 price_history
                                   V4 paper_position · V5 universe · V6 validation_job
                                   V7 watchlist · V8 institutional_13f · V9 scan_pick_report
                                   V10 scan_data_gaps · V11 trade_order
frontend/src/
├── App.tsx         tab router: Radar · Scoreboard · Analyze · Watchlist · Market · Managers · Backtest · Paper ·
│                   Trade · Validate · Ingestion
├── api.ts          fetch wrappers (all /api/v1/*)
├── ErrorBoundary.tsx  per-tab isolation
├── views/          one per tab; AnalyzeView.test.tsx is a unit test (fixtures in __fixtures__/)
└── components/     CandleChart.tsx + CandleChart.test.tsx
frontend/e2e/app.spec.ts   Playwright suite (15 tests: 9 tab smoke tests + 6 flows) — outside src/
```

## API surface (all under `/api/v1`)

- `GET /stocks/{ticker}/analysis` · `/candles` · `/prices` · `/history` · `/stored-bars`
- `GET /etfs/{ticker}/analysis` · `GET /meta`
- Radar/scans: `GET /radar` · `POST /scans` · `GET /scans` · `GET /scans/{id}` · `/scans/{id}/candidates`
- Market: `GET /market/regime` · `GET /market/breadth` · `GET /market/sectors`
- Backtest: `GET /backtests/strategies` · `POST /backtests`
- Paper: `GET /paper/positions` · `POST /paper/positions` · `POST /paper/positions/{id}/close` · `POST /paper/refresh`
- Trading: `GET /trading/overview` · `POST /trading/reviews` · `POST /trading/orders/{id}/submit`
  · `POST /trading/orders/{id}/check` · `POST /trading/cancel-buys` (all behind `TradingAccessGuard`)
- Watchlist: `GET /watchlist` · `POST /watchlist` · `DELETE /watchlist/{symbol}` · `POST /watchlist/check`
  · `GET /watchlist/alerts` · `POST /watchlist/alerts/{id}/read` · `POST /watchlist/alerts/read-all`
- Ingestion: `GET /ingestion/status` · `POST /ingestion/runs`
- 13F managers: `GET /managers` · `POST /managers` (`{"cik"}`) · `DELETE /managers/{cik}` · `POST /managers/load`
  · `GET /managers/load-status` · `GET /managers/{cik}/holdings`
- Universes: `GET /universes` · `GET /universes/{name}/symbols` · `POST /universes/refresh`
- Validation: `POST /validation/jobs` · `GET /validation/jobs` · `GET /validation/jobs/{id}`
  · `GET /validation/jobs/{id}/result` · `POST /validation/jobs/{id}/resume`
  · `GET /validation/patterns` · `/bias` (legacy sync endpoints) · `GET /validation/coverage`

## Validation jobs — the async study engine (`analysis/validation/`)

This is the newest and most-delicately-invarianted subsystem. Three kinds:
`PATTERNS` (forward-return study of candle-pattern events at 5/10/21d horizons
vs a baseline + matched-context cells, dev/OOS split, Benjamini-Hochberg q-values,
cluster-bootstrap CIs), `BIAS` (reconstruct the directional-bias score at sampled
historical dates, measure subsequent returns per score bucket vs benchmark),
`BACKTEST` (per-symbol strategy rollup → aggregate stats).

Job lifecycle in `ValidationJobService` / `ValidationJobStore`:

- `submit()`: serializes params, checks `equivalentJob()` — an existing
  QUEUED/RUNNING job with identical kind+params is *reused* (returns its view),
  an INTERRUPTED/FAILED one is *resumed*; otherwise creates a row, populates
  `validation_job_symbol` rows + totals, dispatches to a bounded executor.
- `runJob()`: **atomic claim** `QUEUED→RUNNING` via single UPDATE
  (`jobs.claim(id)`) — only one worker can win; then scans each symbol in a
  streamed loop (`streamEvents` → `Aggregator`), marking `DONE`/`FAILED`/`SKIPPED`
  per symbol; on finish writes `result` JSON + status `COMPLETE`.
- **Recovery**: on boot, `QUEUED` jobs are re-dispatched; only `RUNNING` is
  flipped to `INTERRUPTED` (they may have been mid-flight). Resume/runJob also
  re-populates symbol rows for legacy orphans (rows with zero symbol children).
- Persistence: `validation_job` (status/totals/params/result) +
  `validation_job_symbol` (per-symbol outcome) + `validation_event` (streamed
  study events for PATTERNS). Progressive `doneSymbols` counters drive the UI
  progress bar — do NOT write status fields from outside the service.

**Invariants that must not regress** (each has a regression test):
- Postgres `RETURN_GENERATED_KEYS` needs explicit `new String[]{"id"}` column —
  bare `getKey()` throws on PG (returns whole row).
- `Acc.build(0)` (bootstrapReps=0) must never reach `clusterBootstrapCi95` —
  use `Acc.clusterCount()` for cluster counts.
- `interruptStale` only touches `RUNNING`, never `QUEUED`.
- `submit` dedupe/ resume logic lives in the service — don't duplicate it in callers.

## Data providers & modes

`DATA_MODE=DEMO` (default): fully deterministic synthetic data — no credentials,
no network. `DATA_MODE=LIVE`: Alpaca `/v2` bars + assets (`ALPACA_API_KEY`/
`ALPACA_API_SECRET` via env or `secret.env` — never hardcode), SEC EDGAR companyfacts
(`SEC_USER_AGENT` required by SEC policy).

**SEC 13F holdings** (`thirteenf/`, Managers tab): tracked managers' quarter-end holdings from EDGAR 13F-HR
filings (last `THIRTEENF_QUARTERS`, default 8), with CUSIPs mapped to tickers by OpenFIGI (optional
`OPENFIGI_API_KEY`, about 10x faster). `ThirteenFRunner` loads in the background, one load at a time, on demand
or weekly (`THIRTEENF_CRON`, default Saturday 8 AM America/New_York, only while the app runs). Loading needs LIVE
mode and a non-blank `SEC_USER_AGENT`; otherwise the loader bean is null and the runner reports why
(`unavailableReason`) instead of starting a load that fails for every manager. 13F data is quarter-end holdings
filed up to 45 days late, never live trades. All provider calls go through
`ResilientExecutor` (bounded retry + min-interval rate limiting — Alpaca ~310ms,
SEC ~120ms). Provider failures are never cached; `ProviderUnavailableException`/
`TickerNotFoundException` map to 503/404. The `paper/` ledger is simulated only and never
sends an order.

## Trading — orders at Alpaca (`trading/`)

**Real orders are allowed only through the Trade tab, only when the user clicks, and only with
`TRADING_MODE=REAL`.** Claude never places a real order, and asks before sending a practice one.

- `TRADING_MODE` = `OFF`, `PRACTICE` (default, Alpaca paper account, `ALPACA_API_KEY`) or `REAL`
  (`ALPACA_LIVE_API_KEY`/`ALPACA_LIVE_API_SECRET`). The mode alone picks the account URL (`TradingMode`);
  never use `ALPACA_TRADING_BASE_URL` for orders. Off when `DATA_MODE=DEMO` or the server is not on loopback.
- Flow: `review` saves a `trade_order` row with a unique `client_order_id` → `submit` claims it once → `OrderDesk` sends it.

**Invariants that must not regress** (each has a test in `src/test/.../trading/`):
- No scheduler, scan, ingestion run or exit rule may reach this package (`TradingIsolationTest`).
- Orders never go through `ResilientExecutor` retries or `HttpErrors`. After a timeout or 5xx, look the order
  up by `client_order_id`; never send it again. An `UNKNOWN` order blocks a repeat until it is resolved.
- Every buy is a whole-share limit order with a stop at Alpaca (`oto`, `gtc`), paid from cash, never margin.
  `MAX_ORDER_USD` applies to buys only and must never block a sell.
- Sell order of steps: confirm the stop is cancelled, put a stop on the shares that stay, sell, put the stop back
  if the sell fails. A cancel counts only when the order's own status says so (Alpaca returns 204 either way).
- A stop with status `held` protects nothing: it waits until its buy fills completely.
- Cancel buys one by one. Alpaca's `DELETE /v2/orders` would cancel the protective stops too.
- Never swap a working stop for one at or above the current price (`Holding.stopPrice`).
- `xfwd: true` in `frontend/vite.config.ts` stays: it tells `TradingAccessGuard` who is calling, so another computer
  is refused even when the dev server is started with `--host` (`viteConfig.test.ts`).
- Never log or return keys.

## Testing

```bash
./gradlew clean test          # backend — ~350 tests on H2 (isolated per test)
cd frontend && npm test       # vitest unit tests
cd frontend && npm run test:e2e   # Playwright (needs :5173 + :8080 running)
cd frontend && npm run test:all
```

- `src/test/resources/application-test.properties` pins H2 — tests NEVER touch
  the local `stockradar` DB (a foot-gun that once wiped real data; do not weaken).
- Playwright specs live in `frontend/e2e/`, which `vitest.config.ts` lists in
  `test.exclude`. Don't add `.spec.ts` files under `src/`.
- Non-DB test convention: stores are constructed `new ValidationJobStore(jdbc)`
  etc. — no Spring context in unit tests; tests are fast and parallel.
- Regression coverage already exists for the validation lifecycle in
  `ValidationJobServiceTest` + `ValidationJobStoreTest` +
  `AggregatorMultiClusterTest` (job-15 crash; the class lives in
  `AggReproTest.java`, so search by class name) + `UniverseResolverTest` +
  `StatMethodsTest` + `PatternStudyServiceTest` + `BiasValidationServiceTest` +
  `BacktestServiceTest`/`StrategyValidationTest`/`BacktestEngineTest` +
  `PaperTradingServiceTest` + `IndicatorsTest` (hand-verified RSI/MACD/SMA values).

## Recently fixed bugs (do not reintroduce)

1. **`POST /validation/jobs` → 409 + orphan QUEUED jobs** — `getKey()` on Postgres
   returned the whole inserted row → `InvalidDataAccessApiUsageException` →
   `IllegalStateException` → controller 409; INSERT had committed → orphaned rows
   stuck QUEUED forever. Fixed: explicit `"id"` key column + dedupe + cleanup +
   atomic claim + startup re-dispatch.
2. **Job 15 FAILED after 506/506 DONE: "Index 0 out of bounds for length 0"** —
   `build(0)` reached `means[0]` in `clusterBootstrapCi95` only when ≥2 symbol
   clusters had paired benchmark diffs. Fixed: `clusterCount()` accessor +
   `reps<=0` guard.
3. **React "unique key" console warning** in `ValidationView` patterns table —
   `<>` fragments now `<Fragment key>`.

## Non-bugs (verified by design — don't "fix")

- Radar scan reports `skipped` per symbol (below watchlist floor / liquidity /
  price range / CAN SLIM min / technical min / disallowed regime). A fully-
  `UNFAVORABLE` regime → all 250 skipped, 0 candidates is correct.
- `momentum_breakout` frequently yields 0 trades — strict by design (close>
  SMA50>200, clustered-resistance break, ≥1.2× rel-volume, non-UNFAVORABLE regime).
- Bare `GET /api/v1/etfs` and `GET /api/v1/sectors` 404 — the real endpoints are
  `GET /api/v1/etfs/{ticker}/analysis` and `GET /api/v1/market/sectors`.
- Invalid ticker → 400 ProblemDetail (deliberate).

## Out-of-sample testing rule (backtests)

- Backtest validation jobs hold out the last 30% of the data span by default (`oosFrom`,
  resolved at submit like `devCutoff`). In-sample trades still open at the cutoff are purged.
- Tune strategy settings (`ScoringProperties` thresholds, strategy constants) on in-sample
  results only. Look at the out-of-sample rows once per change; a setting changed after
  reading them makes that period in-sample.
- Walk-forward windows (`BacktestService.WALK_FORWARD_WINDOWS`) only evaluate fixed rules
  across time. Nothing is fitted per window.

## Conventions

- Records + `var` in Java; minimal stream pipelines; JdbcTemplate for hot paths.
- No symbol-row writes or status flips outside `ValidationJobService`.
- New DB schema → new `V#__*.sql` migration; never edit applied ones.
- Frontend: no `.spec.ts` under `src/` (vitest picks it up); e2e → `e2e/`.
- Match the style of the file you're in, even where you'd write it differently.

## Definition of done

Run whichever of these the change touches, and report the actual output. Don't
say "should pass".

- Backend changed → `./gradlew clean test bootJar` is green.
- Frontend changed → `cd frontend && npm test && npm run build` is green.
- Bug fix → a regression test fails without the fix and passes with it.
- Validation-job lifecycle touched → `ValidationJobServiceTest` and
  `ValidationJobStoreTest` pass, and every invariant above still holds.
- UI flow changed → `npm run test:e2e`, if :5173 and :8080 are up. Otherwise
  say that e2e wasn't run.
