# Enhancement Report — Intelligent Stock & ETF Research Platform

Implementation of the master enhancement prompt. All changes preserve the existing
Spring Boot + React architecture; nothing was rebuilt.

## What existed before (audit)

- Spring Boot 4.1.2 / Java 17 backend, PostgreSQL `stockradar` (H2 in tests), Flyway V1–V4.
- Alpaca REST integration (`RestClient` + `ResilientExecutor`), own `price_bar` store,
  CAN SLIM scoring, technical analysis, market regime, opportunity radar, backtesting,
  Alpaca paper trading, React/Vite dashboard, 233+ backend tests.
- **Analyze page bug (fixed earlier, `40e926f`)**: frontend types mismatched backend JSON —
  `tradeSetup`/`explanation`/classification fields renamed, ErrorBoundary + 11 regression tests.
- **250-stock cap root cause**: `ScanProperties.universeMax=250` applied in BOTH
  `AlpacaUniverseProvider` (`.limit(selection.max())`) and `ScanService` (`subList`).
  Not an Alpaca limit — the app's own default (`8526671`).

## GitHub research (`docs/GITHUB_RESEARCH.md`)

- `xang1234/stock-screener` — port concepts (Minervini template, industry RS, near-miss audit,
  forward-return tracking), not Python code.
- `ta4j` — skipped: latest requires Java 25+; project is Java 17. ~13 candlestick patterns are
  self-contained geometry — hand-rolled is cleaner than pinning an old line.
- `lightweight-charts` — **adopted** (5.3.0, Apache-2.0, `attributionLogo: true`).
- `alpaca-java` — existing hand-rolled integration works; no migration.

## Changes implemented

### Phase 2 — Market coverage (`078a2d6`)
- `symbol_master` (V5): daily NASDAQ Trader `nasdaqtrader.txt` — **13,248 symbols** with
  STOCK/ETF classification, listing exchange (Q=Nasdaq, N=NYSE, P=Arca, Z=BZX, A=American),
  active flags, test issues excluded.
- `index_constituent` (V5): **S&P 500 = 503** (en-Wikipedia), **Nasdaq-100 = 99**
  (de-Wikipedia — en page dropped its constituents table; fallback chain in
  `UniverseRefreshService`). `first_seen`/`removed_date` track membership changes.
- `universe_refresh` (V5): per-source freshness log.
- Named universes in `UniverseCatalog`: `SP500`, `NASDAQ100`, `NASDAQ_ALL` (4,318),
  `NASDAQ_ETFS` (1,278), `ETFS` (5,787), `ALL` (13,247 deduped), `ALPACA_LIQUID` (dynamic).
- `app.scan.universe` (env `SCAN_UNIVERSE`) selects the scan universe; `scan_run.universe`
  recorded; existing eligible/analyzed/skipped/candidate counts retained.
- `SCAN_UNIVERSE_MAX=0` → full ranked universe (was hard-capped at 250).
- Endpoints: `GET /api/v1/universes`, `GET /api/v1/universes/{n}/symbols`,
  `POST /api/v1/universes/refresh`.

### Phase 3 — Candlestick engine (`5591068`)
- `CandleMetrics`: body/shadows/range, body-ratio, close-position, direction.
- `CandlePatterns`: hammer, shooting star, doji, spinning top, bullish/bearish engulfing,
  piercing line, dark cloud cover, inside bar, harami, morning/evening star,
  three white soldiers/black crows — all scaled to the instrument's 14-bar average range
  and volume, never hardcoded point sizes.
- `MarketStructure`: strict-pivot swings, HH/HL/LH/LL trend, clustered S/R zones
  (±25% of close, touch counts + test dates), breakout vs significant overhead resistance,
  pullback toward SMA20/50/support.
- `CandleAnalysisService`: context wrapping — trend alignment, S/R proximity, volume
  confirmation, invalidation condition, quality score, plain-language explanation.
  Last bar dated today = still-forming, excluded from confirmation logic.
- `GET /api/v1/stocks/{t}/candles?limit=` — candles + full analysis block (chart source).

### Phase 4 — Chart dashboard (`9939e54`)
- `CandleChart.tsx`: candles, volume histogram, SMA20/50/200, S/R price lines (max 5 nearest),
  fresh-pattern markers, clickable chips → explanation + invalidation.
- TradingView attribution enabled; ResizeObserver guarded; malformed-payload guards.

### Phase 5 — ETF & market (`2681006`)
- `GET /api/v1/etfs/{t}/analysis`: fund methodology — MA-stack trend, 1M/3M/6M returns,
  RS vs SPY, dollar-volume liquidity, 52-week position, leveraged/inverse name flags.
  **No** CAN SLIM/EPS/debt for ETFs; expense ratio/AUM/holdings reported as
  unavailable (providers don't carry them), never fabricated.
- `GET /api/v1/market/sectors`: SPDR sector-ETF relative strength; missing funds
  listed as unavailable, not silently skipped. Verified live: XLF +4.4%, XLE +6.5%, XLK −8.3%.
- Radar candidates enriched with `assetType` from the symbol master at read time.
- `MarketBreadth` already reports universe label + symbol counts (unchanged, spec-compliant).

## Tests

- Backend: 268 tests green (`./gradlew test`) — includes 20 candle-engine, 8 universe,
  3 ETF tests added this work.
- Frontend: 13 Vitest tests green (`npm test`); `npm run build` clean.
- Live-verified: universe refresh counts, `/candles` on MSFT, `/etfs/QQQ`, `/market/sectors`.

## How to run

```bash
# backend (live data needs ALPACA_API_KEY/ALPACA_API_SECRET, e.g. in secret.env)
./gradlew bootRun
# one-time universe bootstrap (master + index constituents)
curl -X POST localhost:8080/api/v1/universes/refresh
# scan full S&P 500, uncapped
SCAN_UNIVERSE=SP500 SCAN_UNIVERSE_MAX=0 ./gradlew bootRun
# frontend
cd frontend && npm install && npm run dev
```

## Provider limitations (unchanged, documented)

- Alpaca free tier: IEX feed, 15-min delayed bars; some symbols (e.g. BRK.A) reject.
- Fund metadata (expense ratio, AUM, holdings) not available via configured providers —
  reported as unavailable; a fund-data provider could be added later.
- en-Wikipedia dropped the Nasdaq-100 table; de-Wikipedia is the current source —
  `first_seen`/`removed_date` makes membership drift auditable.
- Full-universe scans analyze each symbol individually: `ALL` (~13k) is throughput-bound;
  `SP500`/`NASDAQ_ALL` with `SCAN_UNIVERSE_MAX=0` is the practical broad scan.

## Deferred

- ta4j integration (Java 17 incompatible w/ current releases).
- Intraday candle analysis (spec made it optional; engine is daily/weekly-ready).
- Weekly bars: engine accepts any PriceBar list; aggregation not yet exposed as an endpoint param.
- Paper-trading automation remains disabled by default (spec requirement; unchanged).
