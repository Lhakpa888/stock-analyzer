# External repository research — 2026-11-14

Comparison of open-source projects against this application (Java 17 / Spring Boot 4 backend,
React+TS frontend, PostgreSQL `stockradar` / H2 tests, Alpaca market data, own OHLCV `price_bar`
store used by scans, backtests and paper trading).

## 1. xang1234/stock-screener — https://github.com/xang1234/stock-screener

- **Stack/architecture**: Python FastAPI + React + PostgreSQL + Redis + Celery; MCP server
  (`stockscreen-mcp`) serving daily snapshots. Multi-market (12 exchanges).
- **Relevant source**: `scanners/scan_orchestrator.py` (multi-screener coordination, shared
  data preparation), `scanners/data_preparation.py` (fetch once, fan out), `BaseStockScreener`
  abstract contract, breadth module (StockBee-style), group ranking + RRG modules.
- **Useful features**: Minervini trend template (RS>70–80, stage-2 MA alignment 50>150>200,
  30%+ above 52w low), CANSLIM, IPO / Volume Breakthrough / VCP / high-tight-flag screens,
  80+ composable filters, composite scoring, market-health overlay, breadth incl. **T2108**,
  industry-group RS rankings with **Relative Rotation Graph** (RS-Ratio vs RS-Momentum),
  `audit_stocks` near-miss reporting ("fails exactly one rule"), `screen_track_record`
  (median 5/20/60-session forward returns of screen entrants), `what_changed` screen
  entry/exit diffing.
- **Already present here**: CAN SLIM components + total, technical score, market regime,
  breadth (A/D, %above SMA50/200, NH/NL), stored-bar scanning, backtest of strategies,
  per-candidate reasons.
- **Missing here**: Minervini stage-2 template, industry/sector group RS rankings and
  rotation, T2108-style breadth oscillator, near-miss audit (one-rule-away), screen
  membership tracking over time (entries/exits + forward-return track record), composite
  multi-screen scores.
- **Reuse opportunity**: algorithms are directly portable as *specifications* (the code is
  Python — no drop-in). The highest-value, lowest-risk ports: (a) Minervini trend template as
  a second classifier next to `OpportunityClassifier`; (b) near-miss reporting — our
  `classification.reasons` already list failed rules, so a "one rule away" flag is a small
  addition; (c) scan-entry tracking: persist which tickers enter the candidate set per run
  (schema exists via `scan_candidate`) and compute forward returns from stored bars.
- **Integration complexity**: medium-high — concepts port, code does not.
- **Maintenance/license**: actively developed (v1.0.0 + releases); license to verify before
  lifting any code verbatim (port rules/formulas, not code).
- **Recommendation**: adopt features a–c incrementally; do not adopt the stack.

## 2. ta4j — https://github.com/ta4j/ta4j

- **Relevant source**: `org.ta4j.core.indicators.*` (hundreds of indicators: SMA/EMA/RSI/MACD/
  ATR/OBV/VWAP, candlestick geometry `CandleBodyIndicator`, `Upper/LowerShadowIndicator`,
  `CandleRangeIndicator`, pattern indicators — Hammer, Piercing Line, Three Black Crows /
  White Soldiers, plus market-structure: price clusters, anchored VWAP, Wyckoff phase),
  `Rule`/`Strategy`/`Indicator` APIs, `BarSeriesManager`, `BacktestExecutor`, execution-cost
  models, walk-forward tooling.
- **Important constraint**: current ta4j (0.24+; README shows 0.28.0) requires **Java 25+**.
  This project is pinned to **Java 17**. Only older lines (≈0.18 and earlier, still on Maven
  Central, MIT) compile under Java 17 — those include the core BarSeries/indicators/rules but
  fewer of the newest candlestick/structure indicators.
- **Already present here**: SMA/EMA/RSI/MACD/ATR, relative volume, 52w stats, acc/dist days,
  own deterministic backtest engine (next-open fills, intra-bar stops, costs absent).
- **Missing here**: candlestick-pattern indicators, richer indicator catalog, cost/slippage
  models in backtests, walk-forward harness.
- **Reuse opportunity**: (a) pull in the Java-17-compatible ta4j line purely as an indicator
  catalog — especially candlestick geometry + pattern indicators for the candle engine;
  (b) keep our `BacktestEngine` (already verified, matches our stored-bar model) but consider
  ta4j's cost models for a slippage/commission option.
- **Integration complexity**: low-medium for indicators (map `PriceBar`→`Bar` once); higher
  for the full strategy stack (duplicates our engine).
- **Maintenance/license**: MIT, very active (dependabot, frequent releases). Risk: Java-25
  requirement means we pin an older line; that pin must be revisited if the project upgrades
  JDKs.
- **Recommendation**: candidate dependency for the candlestick engine (older line, MIT).
  Acceptable; alternatively implement the small set of patterns we need (~15 rules are
  self-contained geometry) to avoid a version-pinned dependency. Decide per pattern count.

## 3. tradingview/lightweight-charts — https://github.com/tradingview/lightweight-charts

- **Relevant features**: `CandlestickSeries`, `HistogramSeries` (volume), `LineSeries` (SMA
  overlays), `createSeriesMarkers` (entry/stop/signal markers on bars), price lines
  (support/resistance), pan/zoom, crosshair, ~46KB gzipped, first-class TS types.
- **Already present here**: **no chart component at all** — the Analyze page renders
  numbers/tables only.
- **Missing here**: any price visualization. This is the standard, purpose-built chart lib.
- **Reuse opportunity**: direct npm dep (`lightweight-charts`, latest 5.x). Serve stored bars
  from `price_bar` via a `/api/v1/stocks/{sym}/candles` endpoint; overlay SMA50/200 as line
  series; plot entry/stop/scenario markers from `tradeSetup`.
- **Integration complexity**: low.
- **Maintenance/license**: Apache-2.0, ~18k stars, actively maintained. **Attribution
  requirement**: license requires the NOTICE attribution + a visible tradingview.com link —
  satisfied via the built-in `attributionLogo` chart option plus a notice in the footer/docs.
- **Recommendation**: adopt. No competing chart lib exists in the project to preserve.

## 4. alpacahq/alpaca-java — https://github.com/alpacahq/alpaca-java

- **Relevant features**: official new-generation SDK (repo created 2026-06, releases v0.1.x/
  0.2.0-SNAPSHOT), Java 17+, generated REST clients from Alpaca OpenAPI specs, handwritten
  WebSocket + SSE clients, `AlpacaClient` facade, pagination + async helpers, Apache-2.0.
- **Already present here**: hand-rolled `RestClient` integration — assets, snapshots, bars,
  with `ResilientExecutor` (retry/backoff/min-interval), `HttpErrors` translation, H2/Postgres
  store. Verified live; tests mock the HTTP layer.
- **Missing here**: WebSocket streaming, corporate-action SSE, generated-model type safety,
  built-in pagination.
- **Reuse opportunity**: replace HTTP plumbing eventually; nothing about our usage (daily
  bars, snapshots, asset list, all simple GETs) is underserved today.
- **Integration complexity**: medium — would re-plumb `provider/alpaca/*` and invalidate the
  mock-server test seams; also forces dependency alignment on a brand-new artifact.
- **Maintenance/license**: Apache-2.0, official, but *young* (first release 2026-07); API
  churn expected.
- **Recommendation**: keep the existing integration (works, tested, no missing feature we
  need). Revisit if/when streaming or broker endpoints are required — at that point the SDK
  is the right call rather than more handwritten HTTP.

## Additional repos — none added

The brief allows up to two more repos "only if they provide meaningful functionality missing
above". For the candlestick engine, ta4j already covers candle geometry + pattern detection,
and lightweight-charts covers visualization; stock-screener supplies the screening-methodology
reference. A dedicated Java candlestick lib beyond ta4j (e.g., TA-Lib bindings — native code,
stale) adds packaging risk without new capability. **No additional repos adopted.**

## Net recommendations

1. **lightweight-charts** — adopt for OHLCV candle charts + signal markers (Apache-2.0,
   include attribution link).
2. **ta4j** — adopt only if we want the full pattern catalog; else hand-implement the ~15
   candle rules we need (they're simple geometry over stored bars). Pin to a Java-17
   compatible line if used; document the JDK constraint.
3. **stock-screener** — port features, not code: Minervini template, near-miss audit,
   scan-membership tracking with forward-return record. Largest functional gap vs. our app.
4. **alpaca-java** — do not adopt now; keep the working integration.
