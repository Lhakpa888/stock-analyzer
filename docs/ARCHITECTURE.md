# Architecture & Implementation Plan

## 1. Style
The backend is a **Spring Boot modular monolith**. A React/TypeScript SPA in `frontend/` talks to it.
No Python service yet: every Phase 2–5 calculation is deterministic arithmetic that is easy to test in Java. If a Python service is added later, it will be for research notebooks only, and that need must be justified first.

```
frontend (React + TS + lightweight-charts)
        │  REST /api/v1  (OpenAPI at /swagger-ui.html)
backend  com.lhakpa.stock_analyzer11102026
 ├── api            controllers, DTOs, ProblemDetail error mapping, ticker validation
 ├── application    AnalysisService (orchestration), explanation generator
 ├── analysis
 │    ├── technical   pure indicator functions, TechnicalSnapshot, TradeSetupEvaluator, TechnicalSetupScorer
 │    ├── canslim     one scorer per letter (C,A,N,S,L,I,M), CanSlimScorer
 │    ├── market      MarketRegimeAnalyzer
 │    ├── institutional InstitutionalConvictionScorer
 │    └── scoring     ResearchClassifier, ComponentScore, config properties
 ├── domain         immutable records: PriceBar, PriceSeries, FinancialFact, FundamentalsSnapshot, HoldingsSummary, Provenance
 ├── provider       MarketDataProvider / FundamentalsProvider / InstitutionalDataProvider
 │    ├── demo      clearly labeled SYNTHETIC fixtures (offline, no keys)
 │    ├── sec       SEC EDGAR companyfacts (fundamentals)
 │    ├── alpaca    Alpaca v2 bars (adjusted OHLCV)
 │    └── support   retry + rate limiter + data-quality validator
 └── persistence    JPA entities + Flyway migrations (analysis history)
```

The analysis packages never import `provider` implementations or Spring web types, so they can be tested without a Spring context.

## 2. Key design rules
- **Missing ≠ pass.** Each component returns a `ComponentScore` with a status (`PASS`, `PARTIAL`, `FAIL`, `INSUFFICIENT_DATA`) plus evidence, warnings and missing-metric lists. A missing input always scores **0 points** for its sub-criterion.
- **Point-in-time.** Every financial fact carries a `filed` date. `FundamentalsSnapshot.asOf(date)` hides facts filed after that date and picks the latest restatement filed on or before it. This is the basis for Phase 5 backtests.
- **Provenance.** Each report lists `DataSourceInfo(source, retrievedAt, asOf, synthetic)` for prices, benchmarks, fundamentals and holdings. It also includes `calculationVersion` and `dataCompletenessPct`.
- **Separate scores.** CAN SLIM (0–100), Technical Setup (0–100) and Institutional Conviction (0–100) are never combined. The classifier reads them as separate inputs.
- **Market gate.** An `UNFAVORABLE` regime caps the classification at `WATCHLIST` and adds an explicit risk flag.
- **No fabrication.** If a provider fails, the app raises `ProviderUnavailableException` and returns HTTP 503. Demo mode is opt-in, and every demo response is flagged `synthetic=true`.
- **Explanations are templated** from computed outputs only. No LLM is used in this phase.

## 3. Default CAN SLIM weights (configurable via `app.scoring.*`)
These weights are an application-specific proposal, **not** an official CAN SLIM formula.

| Letter | Max | Sub-criteria (defaults) |
|---|---|---|
| C | 20 | Latest-quarter YoY EPS growth ≥25% → 12 (≥12.5% → 6, >0 → 3). Revenue YoY ≥20% → 4 (>0 → 2). EPS acceleration → 4 |
| A | 15 | EPS CAGR over ≥3 annual periods ≥25% → 8 (≥15% → 5, >0 → 2). Every year up → 4 (all but one → 2). ROE ≥17% → 3 |
| N | 10 | Within 5% of 52-week high → 5 (within 15% → 3). Verified catalyst → 5 (*no provider yet: reported missing*) |
| S | 10 | Up/down volume ratio (50 bars) ≥1.25 → 5 (≥1.0 → 3). Avg dollar volume ≥ $20M → 3 (≥ $5M → 1). Accumulation days > distribution days (25 bars) → 2 |
| L | 15 | Weighted RS proxy (40/20/20/20 quarterly weights) minus benchmark ≥ +20pp → 9 (≥10 → 6, >0 → 3). Beats benchmark over 3m / 6m / 12m → 2 each |
| I | 10 | Tracked holders ≥3 → 4 (≥1 → 2). Net accumulation > 0 → 4 (= 0 → 2). New positions → 2. Stale filings are flagged |
| M | 20 | FAVORABLE → 20, UNCERTAIN → 10, UNFAVORABLE → 0 |

Market regime (S&P 500 proxy SPY and Nasdaq-100 proxy QQQ). For each index, health = points for close>SMA200, close>SMA50, SMA50>SMA200, and fewer than 5 distribution days in the last 25 sessions.
- **FAVORABLE:** both indexes have health ≥3/4 and 20-day realized volatility is below 30%.
- **UNFAVORABLE:** either index is below its SMA200 with SMA50<SMA200, or has ≥6 distribution days.
- **UNCERTAIN:** everything else.

## 4. Classification
`INSUFFICIENT_DATA` is checked first. The other rules are then applied in order.

| Classification | Rule (defaults) |
|---|---|
| INSUFFICIENT_DATA | Data completeness < 50% |
| STRONG_BUY_CANDIDATE | CAN SLIM ≥75, Technical ≥70, regime ≠ UNFAVORABLE, C and L not FAIL, completeness ≥70%, valid and non-extended trade setup |
| WATCHLIST | CAN SLIM ≥55 (or would be STRONG but is gated by market or setup) |
| AVOID | Otherwise |

## 5. Database (Flyway, PostgreSQL / H2-PG mode)
- `V1`: `analysis_run` (ticker, timeframe, classification, three scores, completeness, market regime, data mode, calculation version, created_at).
- Planned for Phase 3: `institutional_manager`, `filing_13f` (accession unique, period, filed_at, amendment flag), `holding_13f`.
- Planned for Phase 4: `watchlist_item`, `alert_rule`.

## 6. REST API (v1)
| Method | Path | Purpose |
|---|---|---|
| GET | `/api/v1/stocks/{ticker}/analysis?timeframe=DAILY\|WEEKLY` | Full explainable research report |
| GET | `/api/v1/stocks/{ticker}/prices?timeframe=` | OHLCV and moving averages for charting |
| GET | `/api/v1/stocks/{ticker}/history` | Previous analysis runs |
| GET | `/api/v1/market/regime` | Current market regime with evidence |
| GET | `/api/v1/meta` | Data mode, calculation version, active weights |

Errors use RFC 9457 `ProblemDetail`:
- 400: invalid ticker or timeframe.
- 404: unknown ticker.
- 422: insufficient history.
- 503: provider unavailable.

## 7. Phased plan
1. **Research & architecture.** Done in this document and `RESEARCH.md`.
2. **MVP vertical slice.** Indicators, CAN SLIM, regime, setup, classification, demo + SEC + Alpaca providers, REST, analysis history, React detail page.
3. **Institutional.** SEC 13F ingestion (EDGAR full-index, info-table XML), tracked-manager list, quarter-over-quarter deltas, conviction score from real data, investor explorer UI.
4. **Discovery.** Universe scan job, ranking, filters (optional price band, off by default; $20–$50 when switched on), comparison, watchlist.
5. **Backtesting.** Point-in-time signal replay, SPY benchmark, CAGR/max drawdown/Sharpe/win rate/turnover, costs and slippage, walk-forward. Survivorship caveat (requires a delisted-securities source).
6. **Production.** Alerts, auth (Spring Security), CI hardening, caching with TTL, observability.

## 8. Trade-offs
- In-house indicators vs ta4j: there are few formulas, they are fully tested, and this avoids a dependency. Revisit when more indicators are needed.
- H2 for tests instead of Testcontainers: forced by having no Docker locally. Migrations avoid vendor-specific SQL.
- Demo data is **synthetic** (seeded random walk plus illustrative fundamentals). It is never presented as real market history.
