# Implementation Gap Report — Stock Opportunity Radar

Audit date: 2026-11-10. Backend: Java 17 / Spring Boot 4.1.2. **145 tests, 0 failures.**

## What exists and is verified

| Area | Status | Notes |
|---|---|---|
| CAN SLIM engine (C,A,N,S,L,I,M) | ✅ Complete | Point-in-time fundamentals, explainable `ComponentScore`s, configurable weights/thresholds |
| Technical analysis | ✅ Complete | SMA/EMA/RSI/MACD/ATR/rel-volume/VWAP, pivot & pattern detection, `TradeSetup` with entry/stop/R:R |
| Market regime | ✅ Complete | SPY/QQQ health scoring → FAVORABLE/UNCERTAIN/UNFAVORABLE/UNKNOWN |
| Classification | ✅ Partial | `ResearchClassifier` → STRONG_BUY_CANDIDATE / WATCHLIST / AVOID / INSUFFICIENT_DATA |
| Institutional data | ✅ Partial | HoldingsSummary + conviction scorer; **live 13F ingestion not implemented** (placeholder provider); Dataroma intentionally excluded (ToS) — SEC 13F is the authorized path |
| Market data providers | ✅ Complete | Alpaca (adjusted bars, pagination, retries, rate limit), SEC EDGAR XBRL, deterministic demo fixtures |
| Resilience | ✅ Complete | Retry w/ backoff, min-interval rate limiting, TTL cache, data-quality validation (stale/split/invalid bars) |
| Persistence | ✅ Partial | `analysis_run` history only; **no scan runs, candidates, watchlist, alerts, or outcomes tables** |
| REST API | ✅ Partial | Per-ticker analysis/prices/history/regime/meta; **no scan/radar/watchlist/alert endpoints** |
| Scheduling | ❌ Missing | `app.scan.*` properties reserved; no `@Scheduled` job, no market-calendar awareness |
| Universe selection | ❌ Missing | No stock universe provider or eligibility filters (price/volume/mcap/sector) |
| Opportunity states | ❌ Missing | READY_FOR_REVIEW / APPROACHING_ENTRY / WATCHLIST / INVALIDATED / INSUFFICIENT_DATA engine not built |
| Smart alerts | ❌ Missing | No alert entities, triggers, dedup, cooldown, or delivery |
| 30/60/90-day analyzer | ❌ Missing | No horizon module or scenario engine |
| Backtesting | ❌ Missing | No point-in-time simulation, costs, or performance metrics |
| Frontend | ❌ Missing | No React app exists yet — dashboard must be built |
| Docs | ⚠️ Partial | `docs/RESEARCH.md`, `docs/ARCHITECTURE.md` exist; README, `.env.example`, `docker-compose.yml` missing |

## Phase 2 scope (this iteration)

Daily scan pipeline: universe provider → per-ticker analysis → eligibility filters →
opportunity classification → ranked persistence → scheduled + manual trigger → radar API.

Deferred to later phases: alerts (P3), horizon analyzer (P4), backtesting (P5), React dashboard,
market-holiday calendar (P6 — cron + weekend guard for now), live 13F ingestion (P6).

## Iteration 2026-11-13 — 202 tests green (git: f398f71 → HEAD)

| Item | Status | Verification |
|---|---|---|
| Scan universe: Alpaca snapshots, liquidity-ranked, junk/OTC filtered | IMPLEMENTED_AND_VERIFIED | 10 unit tests; live scan analyzed 250/250 (prev. alphabetical run 231/250) |
| Optional price band (`SCAN_PRICE_FILTER_ENABLED`, `SCAN_MIN_PRICE`, `SCAN_MAX_PRICE`) | IMPLEMENTED_AND_VERIFIED | binding + scan + universe tests |
| PostgreSQL (Postgres.app 16, db `stockradar`) | IMPLEMENTED_AND_VERIFIED | Flyway V1–V3 applied; Hibernate validate OK; analysis runs persisted |
| Daily price history (`price_bar`, `ingestion_checkpoint`) | IMPLEMENTED_AND_VERIFIED | 8 unit tests; live: 5 symbols × 754 bars, rerun inserted 0 (idempotent), bad symbol isolated |
| Financial Health score (`health-2026.11-v1`) | IMPLEMENTED_AND_VERIFIED | 11 unit tests + parser tests; live MSFT 85, NVDA 100, BSY 73.3, JPM INSUFFICIENT_DATA (bank-style) |

Design notes:
- Stored bars use `adjustment=all`; each incremental run re-fetches a 10-day overlap and fully reloads a symbol
  atomically if any stored close changed (split/dividend), so a series never mixes adjustment bases.
- Health metrics older than 15 months vs. the company's latest reported period are ignored and noted
  (caught a live bug: NVDA FCF was computed from a 2012 capex tag before this guard + per-period tag fallback).
- Live scan on 2026-11-13 returned 0 candidates: regime UNFAVORABLE (M=0/20) and no 13F provider (I=0/10)
  cap the attainable CAN SLIM score at 70 vs. a 55 floor; best observed 52. Scoring unchanged — needs a decision.

Known gaps (not started): S&P 500 constituent source (licensing decision), market breadth from stored bars,
research horizons, strategies + backtesting, paper trading, React dashboard, SIC-based sector classification,
Testcontainers (Docker not installed), Java 21 (JDK 17 installed).

## Phase 2 status — backend done, 164 tests green

- **Opportunity engine**: `OpportunityClassifier` (rules documented in its Javadoc, first match wins:
  INSUFFICIENT_DATA → INVALIDATED → READY_FOR_REVIEW → APPROACHING_ENTRY → WATCHLIST → not a candidate).
- **Universe**: `UniverseProvider` with demo + Alpaca `/v2/assets` implementations.
- **Pipeline**: `ScanService` (filters: price, dollar liquidity, CAN SLIM, technical, regime), ranked
  persistence (`scan_run`, `scan_candidate`, Flyway V2); a failure on one ticker is counted and skipped.
- **Scheduling**: `ScanScheduler` (cron in America/New_York, weekend guard); `POST /api/v1/scans` for manual runs.
- **API**: `GET /api/v1/radar`, `/scans`, `/scans/{id}`, `/scans/{id}/candidates`; 404s returned as RFC 9457 errors.

Known limitations:
- Demo profile `AMD` (synthetic) was added so the default filters produce a radar candidate
  (WATCHLIST, CAN SLIM 75 on 2026-11-10). Demo prices are a random walk ending at the system date,
  so the demo radar contents change from day to day. Unit tests pin the clock; the API integration
  tests check structure, not candidate counts.
- No market-holiday calendar yet; holiday runs fall back to stale-bar warnings.
- Market-cap and sector filters need a reference-data provider (not yet available).
- Manual scan trigger has no authentication and no single-flight guard (Phase 6).

## Iteration 3 — breadth, liquid-500 proxy, React dashboard, research horizons (2026-11-14)

- `GET /api/v1/market/breadth` computes point-in-time breadth from stored bars: advance/decline,
  % above SMA50/SMA200 with per-metric denominators, 52-week highs/lows (252 sessions). Benchmarks excluded.
- Ingestion supports `app.ingestion.universe-size` (env `INGESTION_UNIVERSE_SIZE`): top-N Alpaca common stocks
  by session dollar volume, all prices. This is a **liquid-stock proxy, NOT S&P 500 membership** — Alpaca has
  no constituent endpoint. Live run: 501/502 symbols, 363,084 bars, 3y each. Only failure: BRK.A (Alpaca bars
  endpoint uses different symbol notation).
- Live breadth 2026-11-13: 499 measured, 58.6% > SMA50, 57.7% > SMA200, 11 new highs / 3 new lows.
- Trade setup now includes research horizons: deterministic ATR(14) x sqrt(N) expected-move bands at
  5/21/63 sessions around the entry level. Labeled "volatility-scaled band, not a forecast". No probability claims.
- React+TS dashboard in `frontend/` (Vite): Radar, Analyze, Market, Ingestion tabs over `/api/v1`.
  Dev server proxies to :8080. Run: `cd frontend && npm run dev`.
- Tests: 215 green.

## Iteration 4 — Phase 3 backtesting (2026-11-14)

- `POST /api/v1/backtests` + `GET /api/v1/backtests/strategies`. Strategies: `breakout` (mirrors the app's
  confirmed-breakout setup: close > prior-50-bar high, rvol >= configured threshold, above SMA200; ATR/max-loss stop,
  SMA50 or 63-session exit) and `buyhold` baseline.
- Engine: signals on close, fills at next open (no lookahead); intra-bar stops fill at stop or open on gaps;
  all-in sizing; no commissions/dividends/slippage; per-trade R multiples; buy-hold baseline per symbol.
- Live check (5 megacaps, 3y stored bars): 21 trades, 38.1% win rate, +10.99% equal-weight vs +56.67% buy-hold —
  the breakout rules underperformed buy-hold on this sample. Reported as measured.
- Dashboard gained a Backtest tab (strategy select, per-symbol results, expandable trades).
- Tests: 227 green.

## Iteration 5 — Phase 4 paper trading (internal ledger, 2026-11-14)

- `/api/v1/paper/*`: open positions at the latest stored close with an ATR-based stop (mirrors the
  trade-setup evaluator), list with mark-to-market P&L, manual close at latest close, and `refresh`
  that walks stored bars after each entry and applies the breakout exits (intra-bar stop with gap
  handling, close below SMA50, 63-session cap) — recording the actual breach date.
- V4 migration `paper_position` (H2/Postgres portable). Postgres-specific fix: generated keys return
  the whole row, so the `id` column is extracted by name. `IllegalArgumentException` now maps to a
  400 problem detail. Null `exit_price` fixed in the row mapper (wasNull read-order bug).
- Internal ledger only — nothing routed to Alpaca or any broker. Live verified on PostgreSQL.
- Dashboard gained a Paper tab (open/close/refresh, open vs closed tables, P&L totals).
- Tests: 233 green.
