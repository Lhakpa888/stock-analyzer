# APP_CONTEXT: how this application behaves

Audience: Claude (or another coding assistant). Purpose: give a correct model of runtime behavior without re-reading
the codebase.

- Verified by reading the source at commit `ed71a2f` (2026-12-27). The app and tests were not run for this document,
  except for the Trading section, which was written with the feature and checked against Alpaca's practice account.
- **If this file and the code disagree, the code is right.** Re-check any number before relying on it in a change.
- `CLAUDE.md` holds the working rules (how to edit, test, and finish). This file only describes behavior.
- Java paths are relative to `src/main/java/com/lhakpa/stock_analyzer11102026/`.

## 1. Summary

A single-user, local stock-research tool. It fetches prices and filings, scores US stocks with fixed deterministic
rules, ranks candidates, and tests whether those rules worked historically.

- It places orders only when the user clicks, in the Trade tab: at Alpaca's practice account by default, with real money
  only when `TRADING_MODE=REAL`. The Paper tab is a separate internal ledger that never sends anything.
- It uses no LLM or machine learning. Report explanations are templates filled from computed values.
- It has no login. The backend listens on `127.0.0.1` only by default.

```
React 19 + Vite (:5173) --/api proxy--> Spring Boot 4 / Java 21 (:8080) --JdbcTemplate/JPA--> PostgreSQL "stockradar"
                                                |
                    Alpaca (bars, assets) | SEC EDGAR (XBRL facts, 13F) | OpenFIGI (CUSIP -> ticker)
                    NASDAQ Trader + Wikipedia (symbol master, index members)
```

`DATA_MODE=DEMO` (default) uses synthetic data for AAPL, MSFT, GOOG, NVDA, INTC, AMD, SPY, QQQ.
`DATA_MODE=LIVE` uses the real providers. `config/AppConfig.java` does all of the wiring and mode switching.

## 2. Two price paths (most important fact)

| | Provider path | Stored path |
|---|---|---|
| Source | `ProviderGateway.dailyBars` -> Alpaca, cached 15 min | `ingestion/PriceBarStore` -> table `price_bar` |
| Filled by | Each request | Ingestion runs only (LIVE mode only) |
| Used by | Analyze report, Radar scan, market regime, watchlist observations | Analyze candle chart, backtests, momentum, paper trading, validation, scoreboard, breadth, ETF analysis |

Consequences:
- A ticker can have a full Analyze report but no candle chart (404 from `/candles`) because it was never ingested.
- Empty or old results on stored-path screens usually mean missing ingestion, not a bug.
- In DEMO mode ingestion is unavailable, so synthetic bars never enter `price_bar`.

## 3. Single-stock analysis pipeline

Entry point: `application/AnalysisService.analyzeWithInputs(ticker, timeframe)`. Order of operations:

1. Validate ticker syntax: `^[A-Z]{1,5}([.-][A-Z]{1,2})?$`.
2. Load about 2 years + 30 days of daily bars, then SPY and QQQ. `DataQualityValidator` drops invalid bars and warns
   about stale data (> 5 business days) and possible unadjusted splits. It never repairs values.
3. Load SEC fundamentals filtered to facts filed on or before today, and 13F holdings.
4. Compute indicators, regime, scores, trade setup, classification, bias. Save a row in `analysis_run`.

Missing benchmarks, fundamentals or holdings degrade the report with warnings. Missing prices for the ticker itself fail
the request.

### 3.1 Market regime (`analysis/market/MarketRegimeAnalyzer`)

Health points per index (0-4): close > SMA200; close > SMA50; SMA50 > SMA200; fewer than 5 distribution days in 25
sessions. A distribution day is a fall of at least 0.2% on higher volume than the prior day. Checked in this order:

1. `UNKNOWN`: any index has fewer than 201 bars.
2. `UNFAVORABLE`: any index has (close < SMA200 and SMA50 < SMA200) or at least 6 distribution days.
3. `FAVORABLE`: every index scores 4/4 and has 20-day realized volatility below 30%.
4. `UNCERTAIN`: everything else.

### 3.2 CAN SLIM score, 0-100 (`analysis/canslim/`)

| Key | Max | Points |
|---|---|---|
| C current earnings | 20 | EPS YoY >=25% 12, >=12.5% 6, >0 3; revenue YoY >=20% 4, >0 2; EPS growth accelerating 4 |
| A annual earnings | 15 | EPS CAGR >=25% 8, >=15% 5, >0 2; rises every year 4, all but one 2; ROE >=17% 3 |
| N new highs | 10 | Within 5% of 52-week high 5, within 15% 3; catalyst 5 (**no data source, never awarded**) |
| S supply/demand | 10 | Up/down volume >=1.25 5, >=1.0 3; dollar volume >=$20M 3, >=$5M 1; accumulation > distribution days 2 |
| L leadership | 15 | Weighted return minus SPY >=20pp 9, >=10pp 6, >0 3; beats SPY over 3m, 6m, 12m 2 each |
| I institutions | 10 | Tracked holders >=3 4, >=1 2; net buying 4, neutral 2; any new position 2 |
| M market | 20 | FAVORABLE 20, UNCERTAIN 10, otherwise 0 |

- The highest reachable total is 95 because the catalyst points have no source.
- Missing input earns 0 points and lowers `completenessPct` (available metrics / expected metrics).
- Component status: `INSUFFICIENT_DATA` if no metric is available, else `PASS` >= 70% of max, `PARTIAL` >= 35%, `FAIL`.
- Four metrics never have a source (earnings surprise, catalyst, peer comparison, float), so completeness is never 100%.

### 3.3 Technical score, 0-100 (`analysis/technical/TechnicalSetupScorer`)

Trend 25 (close > SMA50 10, SMA50 > SMA200 10, close > SMA200 5); SMA200 rising 10; RSI14 in 50-70 10 (40-50 or 70-80
gives 5); MACD histogram > 0 10; within 25% of 52-week high 10; at least 30% above 52-week low 5; setup pattern 25/18/10
(confirmed breakout / pullback / near pivot); ATR <= 4% of price 5.

### 3.4 Setup pattern and trade setup

Pivot = highest high of the prior 20 daily bars (10 on weekly). `TechnicalAnalyzer.detectPattern`, first match wins:

| Pattern | Condition | Trade setup status |
|---|---|---|
| `BREAKOUT_CONFIRMED` | close > pivot, relative volume >= 1.4 | `VALID`, entry = pivot |
| `BREAKOUT_UNCONFIRMED` | close > pivot, relative volume < 1.4 | `REJECTED` |
| `PULLBACK_TO_SUPPORT` | close > SMA50 > SMA200, within 1 ATR of SMA20 or SMA50, close <= 97% of pivot | `VALID`, entry = last close |
| `NEAR_PIVOT` | same uptrend, close >= 95% of pivot | `PENDING_TRIGGER`, entry = pivot |
| `NONE` | anything else | `REJECTED` |

`TradeSetupEvaluator`: any close below SMA200 is `REJECTED`. Stop = max(entry - 2 x ATR14, entry x 0.92), so the closer
one. `extended` = price more than 5% above entry. Targets: 2R, 3R, +20%, and the 52-week high if above entry.

### 3.5 Two classifiers (do not confuse them)

**`analysis/scoring/ResearchClassifier`** labels the Analyze report:
1. `INSUFFICIENT_DATA`: completeness < 50%.
2. `STRONG_BUY_CANDIDATE`: CAN SLIM >= 75, technical >= 70, regime FAVORABLE or UNCERTAIN, C and L neither FAIL nor
   INSUFFICIENT_DATA, completeness >= 70%, setup `VALID` and not extended.
3. `WATCHLIST`: CAN SLIM >= 55.
4. `AVOID`: otherwise.

**`analysis/opportunity/OpportunityClassifier`** labels Radar candidates and watchlist states, first match wins:
1. `INSUFFICIENT_DATA`: completeness < 50% or technical score has insufficient data.
2. `INVALIDATED`: setup `REJECTED`, or close below stop, or C or L is FAIL.
3. `READY_FOR_REVIEW`: the same score, regime and setup thresholds as STRONG_BUY_CANDIDATE.
4. `APPROACHING_ENTRY`: CAN SLIM >= 55, regime FAVORABLE or UNCERTAIN, pattern NEAR_PIVOT or PULLBACK_TO_SUPPORT.
5. `WATCHLIST`: CAN SLIM >= 55.
6. Empty: not a candidate. The watchlist records this as `BELOW_FLOOR`.

### 3.6 Informational scores (never change either classification)

- **Financial health** (`analysis/health/`): leverage 25, liquidity 20, cash flow 20, profitability 15, ROE 10, interest
  coverage 10. STRONG >= 70, ADEQUATE >= 45. Unlike CAN SLIM, missing parts are removed from the denominator.
- **Institutional conviction** (`analysis/institutional/`): breadth 40, net change 35, new positions 15, weight 10. The
  separate CAN SLIM "I" component does count.
- **Directional bias** (`analysis/forecast/`): trend 25, momentum 25, structure 20, patterns 10, volume 10, regime 10.
  BULLISH >= 62, BEARISH <= 38. The 20-session range is an ATR band, not a price target.

Thresholds live in `analysis/scoring/ScoringProperties` (`app.scoring.*`), except those hard-coded in individual scorers.

## 4. Subsystems

### Radar scan (`application/ScanService`)
- Trigger: `POST /scans` (async; 409 if one is running) or the scheduler. One scan slot is shared by both.
- Universe: `ALPACA_LIQUID` (live, ranked by dollar volume) or a stored universe. Capped at 250 by default.
- Per ticker: analyze -> Radar state -> eligibility: 50-day dollar volume >= $5M, CAN SLIM >= 55, optional price band
  (off by default). One failing ticker is counted as skipped and never aborts the scan.
- Results are ranked by CAN SLIM only, not by state, so an `INVALIDATED` stock can rank first.
- Each candidate gets a frozen JSON snapshot (`scan_pick_report`); opening a pick report never recalculates it.
- A scan still `RUNNING` at boot is marked `FAILED`.

### Ingestion (`ingestion/`)
- First load: 3 years. Later runs re-fetch a 10-day overlap. If an overlapping close differs by more than 0.01%, the
  symbol is fully reloaded in one transaction, because a split or dividend changed the adjusted history.
- Today's bar is excluded before 16:15 New York time.
- Default symbols: benchmarks, `INGESTION_SYMBOLS`, top N by liquidity if `INGESTION_UNIVERSE_SIZE` > 0, and Radar tickers
  from the last 90 days.
- After a run finishes, it runs the watchlist check and then the paper exit rules, each isolated from the other's failure.

### Backtests (`analysis/backtest/`)
- `BacktestEngine`: one position per symbol, signal on close, fill at next open, intra-bar stops, gap through a stop
  fills at the open. Default cost 5 bps per side, slippage 0, `ALL_IN` sizing. No portfolio-level capital limit.
- Strategies: `buyhold`; `breakout` (50-bar high, 1.4x volume, above SMA200); `momentum_breakout` (clustered resistance,
  1.2x volume, close > SMA50 > SMA200); `pullback_entry` (uptrend pullback with a reversal bar).
- The last two skip entries when the regime is `UNFAVORABLE`. `breakout` has no regime filter.
- Except `buyhold`, exits are: stop, close below SMA50, or 63 sessions.
- `analysis/momentum/` is a separate monthly portfolio test: top 20 by 12-month return skipping the last month, from the
  500 most liquid stocks, holding cash when SPY is below its SMA200. A quarterly "book" variant exists in the API only.

### Validation jobs (`analysis/validation/`)
- Kinds: `PATTERNS`, `BIAS`, `BACKTEST`. Async, 2 workers, per-symbol progress saved, resumable.
- Status: `QUEUED -> RUNNING -> COMPLETE | FAILED | INTERRUPTED`. At boot, RUNNING becomes INTERRUPTED and QUEUED is
  dispatched again. An identical submission reuses the existing QUEUED, RUNNING, INTERRUPTED or FAILED job.
- The last 30% of the date span is out-of-sample by default. The cutoff is saved with the job so a resume reuses it.
- In-sample observations whose outcome window crosses the cutoff are purged.
- PATTERNS and BACKTEST evidence labels need at least 30 observations and use symbol-clustered bootstrap ranges. PATTERNS
  also applies a Benjamini-Hochberg correction (q < 0.10).
- BIAS gives a verdict sentence instead. It needs at least 150 samples, 40 of them out-of-sample, and at least 20
  out-of-sample samples in each score bucket it compares.
- Read the invariants in `CLAUDE.md` before editing this package.

### Paper trading (`paper/`)
- Opens at the latest stored close with the same stop rule as 3.4. Exits: stop, close below SMA50, or 63 sessions.
- The ledger keeps entry-date prices and converts stored bars by an adjustment factor. A position with no stored bar on
  its entry date stays open and shows a problem message.

### Trading (`trading/`)
- Working rules and invariants: "Trading" in `CLAUDE.md`. Alpaca is the source of truth for fills, positions and open
  orders; the `trade_order` table holds only reviewed orders and their outcome.
- `TradingProperties.offReason` decides once at startup whether trading is on. When off, the service has no Alpaca client.
- `TradingService` reviews and submits, one action at a time. `SellFlow` and `ProtectFlow` run the multi-step orders,
  `OrderDesk` sends and looks up, `Holding` holds the rules about one stock's position and open orders.
- `trade_order.status`: `REVIEWED`, `SUBMITTING`, `ACCEPTED` (Alpaca has it, not necessarily filled), `REJECTED` (Alpaca
  refused, with its reason), `NOT_SENT`, `UNKNOWN`. A row left `SUBMITTING` by a restart becomes `UNKNOWN`.
- A review is valid for 10 minutes. Cash, the dollar cap, market hours and the position are checked again at submit.
- An unknown order counts as "not placed" once Alpaca has had no record of it for 2 minutes. For a sell, the stop is then
  put back.
- Available cash = account cash minus open and unknown buys, and never more than Alpaca's `non_marginable_buying_power`.
- Seen on the practice account (2026-12-29): a reused `client_order_id` gives 422; shares held by a stop cannot be sold
  (403); an open buy-plus-stop order does not block a sell of the same stock; cancelling a cancelled order returns 204.
- From Alpaca's documentation: a plain open buy does block a market sell (wash trade rule), so it is cancelled first.

### Watchlist (`watchlist/`)
- Alerts on transitions only: `STATE_CHANGE`, `BREAKOUT`, `STOP_HIT`. Adding a symbol records a baseline without alerting.
- Unique per symbol, type and trading day. Saved stops are rescaled when price history is re-adjusted.

### Scoreboard (`application/scoreboard/`)
- Recomputed on each request from completed LIVE scans. Entry = next session's open, exit = close of session 5, 20 or 60,
  compared with the first benchmark (SPY) over the same dates.
- Outcomes: `SCORED`, `PENDING`, `MISSING`, `REPEAT`. Fewer than 30 scored picks gives `TOO_EARLY_TO_TELL`.

### SEC 13F managers (`thirteenf/`)
- 14 funds are seeded. Loads the last 8 quarters, incrementally. Needs LIVE mode and `SEC_USER_AGENT`.
- Changes compare quarter-end holdings filed up to 45 days late. They are not trades.

### Universes (`universe/`)
- `POST /universes/refresh` loads the symbol master and S&P 500 / Nasdaq-100 members. Required once before using any stored
  universe. Membership is current-day only, so historical studies have survivorship bias.

## 5. Schedules (America/New_York, only while the backend runs)

| Job | Default | Enabled by default |
|---|---|---|
| Radar scan | Mon-Fri 16:30 | Yes (`SCAN_ENABLED`) |
| Price ingestion | Mon-Fri 17:15 | **No** (`INGESTION_ENABLED=false`), LIVE only |
| 13F load | Saturday 08:00 | Yes, when LIVE and `SEC_USER_AGENT` is set |

With ingestion off, automatic watchlist checks and paper exits do not run either; they follow an ingestion run.

## 6. UI tab -> API -> code

| Tab | Endpoint (under `/api/v1`) | Backend |
|---|---|---|
| Radar | `/radar`, `/scans`, `/scans/{id}/candidates/{ticker}/report` | `ScanService` |
| Scoreboard | `/scoreboard` | `ScoreboardService`, `PickScoreboard` |
| Analyze | `/stocks/{t}/analysis`, `/stocks/{t}/candles` | `AnalysisService`, `CandleAnalysisService` |
| Watchlist | `/watchlist`, `/watchlist/check`, `/watchlist/alerts` | `WatchlistService` |
| Market | `/market/regime`, `/market/breadth` | `MarketRegimeAnalyzer`, `MarketBreadthService` |
| Managers | `/managers`, `/managers/load`, `/managers/{cik}/holdings` | `SecThirteenFProvider`, `ThirteenFRunner` |
| Backtest | `/backtests`, `/backtests/momentum`, `/momentum/top` | `BacktestService`, `MomentumService` |
| Paper | `/paper/positions`, `/paper/refresh` | `PaperTradingService` |
| Trade | `/trading/overview`, `/trading/reviews`, `/trading/orders/{id}/submit`, `/trading/cancel-buys` | `TradingService` |
| Validate | `/validation/jobs`, `/validation/jobs/{id}/result` | `ValidationJobService` |
| Ingestion | `/ingestion/status`, `/ingestion/runs` | `IngestionRunner` |

The frontend has no calls for: ETF analysis, `/market/sectors`, `/universes`, the momentum "book" endpoints,
`/stocks/{t}/prices`, `/stocks/{t}/history`, `/stocks/{t}/stored-bars`, `/meta`. API client: `frontend/src/api.ts`.

## 7. Failure behavior

| Situation | Result |
|---|---|
| Bad ticker syntax or bad argument | 400 |
| Unknown ticker | 404 |
| No valid price bars | 422 |
| Scan or ingestion already running, or ingestion requested in DEMO mode | 409 |
| 13F load already running or unavailable | **200** with `accepted: false` and a `reason`; check the body, not the status |
| Validation job in a state that cannot resume | 409 |
| Order not allowed (cap, cash, market closed, trading off, already placed) | 409 with the reason |
| Order refused by Alpaca, or its outcome unknown | **200**; read `status` and `message` in the body |
| Trading request without the app's Host, Origin or `X-Stock-App-Trade` header, or from another computer | 403 |
| Provider down after 3 attempts, or credentials missing or rejected | 503 |

Orders are never retried. Of the reads, only HTTP 429, 5xx and network errors are retried, with exponential backoff (`provider/support/ResilientExecutor`).
Failures are never cached and never replaced with invented data.

## 8. Known mismatches (observed, not fixed)

Do not fix these unless asked. Mention them when relevant.

1. **The `breakout` backtest does not match the live rule.** `BreakoutStrategy.java:16` uses a 50-bar high; the live pivot
   (`TechnicalAnalyzer.java:76`) uses 20 bars. The class comment says it mirrors the app's setup. Do not cite its results
   as validation of Radar breakouts.
2. **An unreachable branch.** `OpportunityClassifier.java:86` lists `BREAKOUT_UNCONFIRMED` as APPROACHING_ENTRY, but that
   setup is always `REJECTED`, so line 59 returns `INVALIDATED` first.
3. **An outdated doc.** `docs/ARCHITECTURE.md:53` says FAVORABLE needs 3/4 health; the code requires 4/4.
4. **BIAS jobs admit symbols they cannot score.** `UniverseResolver.java:26` accepts 124 bars, but
   `BiasValidationService.java:101` needs 264. Symbols in between finish as `DONE` with 0 samples, inflating coverage.

## 9. Interpretation limits

- Scores and labels are this app's own rules, not official CAN SLIM or IBD ratings, and not investment advice.
- The free Alpaca IEX feed covers only part of market volume, so the fixed dollar-volume cutoffs are stricter than they
  look. Relative-volume measures are less affected.
- Backtests ignore portfolio capital limits and use today's surviving stocks, which tends to flatter results.
- Never describe an in-sample result, or one with fewer than 30 observations, as evidence of an edge.

## 10. Where to change what

| Task | Start in |
|---|---|
| Score threshold or weight | `analysis/scoring/ScoringProperties.java`, then the scorer |
| Radar filters or universe size | `config/ScanProperties.java`, `ScanService.eligibilityReject` |
| New indicator | `analysis/technical/Indicators.java`, `TechnicalSnapshot.java` |
| New single-stock strategy | Implement `BacktestStrategy`, register in `BacktestService` |
| Data source behavior | `provider/`, wired in `config/AppConfig.java` |
| Database schema | New `src/main/resources/db/migration/V12__*.sql`; never edit applied migrations |
| Order rules or steps | `trading/TradingService.java`, `SellFlow.java`, `ProtectFlow.java` |
| Screen or API call | `frontend/src/views/`, `frontend/src/api.ts` |
