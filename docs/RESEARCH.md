# Phase 1 Research Findings

Research date: 2026-11-10. Repository metrics were pulled live from the GitHub REST API on that date.

## 1. Existing workspace

- Spring Initializr skeleton: Spring Boot 4.1.2, Gradle 9.8.2, single `contextLoads` test. Preserved (package `com.lhakpa.stock_analyzer11102026`).
- Local toolchain: **JDK 17 only** (Corretto 17.0.12), **no Docker**, Node 24 / npm 11.
- Consequences:
  - Code targets Java 17 (prompt asked for Java 21). No Java 21-only language features are used, so upgrading is a one-line toolchain change once JDK 21 is installed.
  - Testcontainers cannot run locally. Tests use H2 in PostgreSQL compatibility mode; the same Flyway migrations target PostgreSQL via the `postgres` profile and `docker-compose.yml`.

## 2. Dataroma access constraints

| Item | Finding |
|---|---|
| robots.txt | `https://www.dataroma.com/robots.txt` returns the home page HTML, not a robots policy. No machine-readable crawl permission. |
| Terms of Service §4 | "The content provided on this site is owned by Dataroma.com. **No republishing, reproducing, redistributing or selling of the content is allowed.** However, you are free to publish small portions of the content for reference purposes, provided you cite Dataroma.com as the source and include a link." |
| Terms §1–3 | Information only, no accuracy guarantee, not a recommendation. |
| API | None published. Content is server-rendered HTML; an RSS feed exists for portfolio updates. |
| Update cadence | Updates follow 13F filing deadlines (45 days after quarter end). On 2026-11-10 the home page showed updates dated 10 Nov 2026 and others still dated 14 Aug 2026. |

**Decision:** The app does **not** scrape, store, or redistribute Dataroma content.
- **Primary institutional source: SEC EDGAR Form 13F** (public-domain U.S. government data). Dataroma's own data is derived from 13F filings.
- A curated, user-editable "tracked managers" list (manager name + SEC CIK) reproduces the "superinvestor" idea from public data.
- The UI may **link out** to the relevant Dataroma page as a cited reference.
- `InstitutionalDataProvider` is an interface, so a licensed feed can be added later without changing business logic.

### 13F semantics enforced by the model
- `periodOfReport` (quarter-end holding date), `filingDate` (SEC acceptance), `ingestedAt` are stored separately.
- Share changes between periods are labeled "change in reported holdings", **not** trades. Intra-quarter activity is unknown.
- 13F covers only long U.S.-listed equity positions of managers with more than $100M in assets. It excludes shorts, most non-U.S. holdings, and cash. Amended filings (13F-HR/A) must supersede the originals. Duplicates are deduplicated by (CIK, period, accession).
- Point-in-time rule: holdings become visible to analysis and backtests **only on or after `filingDate`**.

## 3. Market and fundamental data providers

| Provider | Coverage | Cost / limits | Commercial use | Role in app |
|---|---|---|---|---|
| **SEC EDGAR** (`data.sec.gov/api/xbrl/companyfacts`, `company_tickers.json`, 13F) | XBRL fundamentals (EPS, revenue, net income, equity, shares outstanding) with `filed` date for every fact, plus 13F | Free. Max 10 req/s. Requires a descriptive `User-Agent` with contact email | Public domain | **Fundamentals + institutional (implemented: fundamentals)** |
| **Alpaca Market Data** v2 | US equities OHLCV, `adjustment=all` for splits/dividends, history since 2016 | Free tier: IEX feed, 200 req/min. SIP feed is paid | Per Alpaca terms | **Prices (implemented)** |
| Financial Modeling Prep | Fundamentals, estimates, surprises, float | Free tier heavily limited; paid plans | Commercial license required | Candidate for earnings surprises and float |
| Polygon.io (rebranded Massive) | High-quality SIP OHLCV, corporate actions | Paid for meaningful history | Commercial license | Candidate premium price provider |
| Alpha Vantage | OHLCV, fundamentals, earnings | 25 req/day free | License restricts redistribution | Not selected (rate limits too low) |
| yfinance (Yahoo) | Broad coverage | Unofficial scraping of Yahoo | Yahoo ToS prohibits | **Rejected** (licensing) |

Gaps that the free sources leave **unavailable** (shown as missing, never guessed):
- Earnings surprises / consensus estimates.
- Float.
- Industry-peer universe.
- Market breadth (advance/decline).
- Qualitative catalysts (products, management changes).

## 4. GitHub open-source evaluation

| Repository | Stars | License | Last push | Lang | Verdict |
|---|---|---|---|---|---|
| OpenBB-finance/OpenBB (redirected to `openbq-org/OpenBB`) | 75.3k | "Other" (AGPL-3.0 for the platform) | 2026-11-10 | Python | **Reference only.** AGPL is incompatible with closed deployment, and it is a Python platform. Its provider-abstraction pattern (standard models + fetchers) inspired our `provider` package. |
| polakowo/vectorbt | 9.8k | NOASSERTION (Apache-2.0 + Commons Clause) | 2026-11-08 | Python | **Reject for now.** The Commons Clause restricts selling. A Python service is not justified yet. |
| mementum/backtrader | 23.7k | GPL-3.0 | 2024-08-19 | Python | **Reject.** Stale (no pushes for more than 2 years) and GPL. |
| quantopian/empyrical | 1.5k | Apache-2.0 | 2024-07-26 | Python | **Reimplement formulas** (Sharpe, max drawdown, CAGR) in Java for Phase 5. The original is unmaintained. |
| stefan-jansen/empyrical-reloaded | 133 | Apache-2.0 | 2026-11-08 | Python | Maintained fork. Use as the **reference oracle** for Phase 5 metric tests. |
| ranaroussi/quantstats | 7.8k | Apache-2.0 | 2026-11-02 | Python | Reference for tear-sheet report layout (Phase 5). |
| QuantConnect/Lean | 22.5k | Apache-2.0 | 2026-11-10 | C# | **Reference** for point-in-time data design and fill/slippage models. Too heavy to embed. |
| ta4j/ta4j | 2.5k | MIT (reported as "Other") | 2026-11-10 | **Java** | **Best Java-native candidate** (v0.18). Phase 2 keeps a small set of in-house indicators (SMA/EMA/RSI/MACD/ATR are short, well-specified formulas) tested against Wilder/Appel reference values. Adopt ta4j if the indicator set grows (patterns, more oscillators). |
| TA-Lib/ta-lib-python | 12.4k | BSD-2 | 2026-11-09 | Cython | Reference values for indicator tests. |
| twopirllc/pandas-ta | — | — | — | — | GitHub API returns **Not Found** (repository removed). **Rejected.** |
| ranaroussi/yfinance | 25.9k | Apache-2.0 | 2026-11-09 | Python | **Rejected** as a data source (Yahoo ToS). |
| tradingview/lightweight-charts | 17.8k | Apache-2.0 (attribution required) | 2026-11-10 | TS | **Adopted** for candlestick charts. TradingView attribution is shown in the UI. |
| microsoft/qlib | 50.2k | MIT | 2026-11-04 | Python | Reference for ML research. Out of scope (explainability). |

Selection criteria: maintenance, license compatibility, language fit, and actual usefulness to the project. Star counts were not used on their own. No repository code was copied.
